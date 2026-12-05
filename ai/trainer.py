"""
Orbit AI trainer: teaches the in-game PvP pilot with PPO (proximal policy optimisation) from the
fights it plays in the training arena.

The agent (agent/src/orbit/agent/Ai.java) plays with the current policy and writes every step to
<dir>/rollouts/*.bin and one line per fight to <dir>/episodes.jsonl. This script reads the steps,
improves the policy and writes <dir>/policy.bin, which the running game reloads within a second.
It also writes <dir>/status.json for Orbit's AI page (the progress and understanding bars).

The pilot aims and times its swings itself (built in); the policy learned here decides the movement:
forward/back, strafe, jump, sprint. The observation, action and policy layouts below mirror Ai.java;
change them together.

Run: python trainer.py <dir>. It stops when <dir>/stop appears (Orbit's Stop button) or on Ctrl+C,
and saves a checkpoint after every update, so stopping never loses progress.
"""
import glob
import json
import os
import struct
import sys
import time

import numpy as np
import torch
import torch.nn as nn

import video   # learning from videos: the reader and its behaviour-cloning examples (video.py)

OBS = 44   # the fight (32) and its items (12: mace, pearls, wind charges, webs, golden apples; pearl / launch ready; them
           # webbed; totem, splash potions on it; strength, speed on)
# forward/back (none, W, S), strafe (none, A, D), jump, sprint, and the tactic (AiItems.T_*: none, web, wind-mace,
# golden apple, pearl catch up / diagonal / forward / escape / insta / boosted): the network learns WHEN, the pilot
# knows HOW.
HEADS = [3, 3, 2, 2, 10]
OUT = sum(HEADS)
STEP = OBS + len(HEADS) + 3    # obs, actions, log-prob, reward, done
# Starting habits for a brand-new brain: walk forward, sprint, rarely jump (instead of 50/50 at random).
START_BIAS = [0.0, 1.5, -1.0, 1.0, 0.0, 0.0, 2.0, -2.0, -1.5, 1.5] + [3.0] + [0.0] * 9   # tactics: mostly none at first
HIDDEN = 128
BATCH = 1024                 # decisions per update (one every 4 ticks: about 3.5 min of fighting)
TARGET_STEPS = 2_000_000     # what "version 1 fully trained" means on the progress bar
BC_STEPS = 200_000           # decisions over which copying the videos fades to its floor
BC_FLOOR = 0.3               # that floor, as a share of the start weight


class Policy(nn.Module):
    def __init__(self):
        super().__init__()
        self.body = nn.Sequential(nn.Linear(OBS, HIDDEN), nn.Tanh(), nn.Linear(HIDDEN, HIDDEN), nn.Tanh(), nn.Linear(HIDDEN, OUT))
        with torch.no_grad():
            self.body[-1].bias.copy_(torch.tensor(START_BIAS))

    def logp_entropy(self, obs, act):
        """Log-probability of the actions and the entropy, over as many heads as act has columns (the videos' moves
        cover only the movement heads)."""
        o = self.body(obs)
        logp = torch.zeros(len(obs))
        ent = torch.zeros(len(obs))
        off = 0
        for i, n in enumerate(HEADS[:act.shape[1]]):
            lp = torch.log_softmax(o[:, off:off + n], -1)
            logp = logp + lp.gather(1, act[:, i:i + 1].long()).squeeze(1)
            ent = ent + -(lp.exp() * lp).sum(-1)
            off += n
        return logp, ent


def carry_over(c, policy, value=None):
    """Copies an older brain into this layout: layers of the same shape as they are, a grown output layer row by row
    (new rows keep their start bias), a grown input layer column by column (new inputs start at zero weight, so it
    behaves as before until it learns to use them). False if it doesn't fit at all."""
    def carry(old, module):
        new = module.state_dict()
        with torch.no_grad():
            for k, v in old.items():
                if new[k].shape == v.shape:
                    new[k].copy_(v)
                elif new[k].dim() == v.dim() and new[k].shape[1:] == v.shape[1:] and new[k].shape[0] > v.shape[0]:
                    new[k][:v.shape[0]].copy_(v)
                elif new[k].dim() == v.dim() == 2 and new[k].shape[0] == v.shape[0] and new[k].shape[1] > v.shape[1]:
                    new[k][:, :v.shape[1]].copy_(v)
                    new[k][:, v.shape[1]:].zero_()
                else:
                    return False
        module.load_state_dict(new)
        return True
    try:
        return carry(c['policy'], policy) and (value is None or carry(c['value'], value))
    except (KeyError, RuntimeError, TypeError):
        return False


def value_net():
    return nn.Sequential(nn.Linear(OBS, HIDDEN), nn.Tanh(), nn.Linear(HIDDEN, HIDDEN), nn.Tanh(), nn.Linear(HIDDEN, 1))


def write_policy(path, policy, version):
    """policy.bin: 'OAI1', version, in, hidden, out, then each layer's weights (row-major) and biases."""
    layers = [m for m in policy.body if isinstance(m, nn.Linear)]
    parts = [struct.pack('<5i', 0x3149414F, version, OBS, HIDDEN, OUT)]
    for m in layers:
        parts.append(m.weight.detach().numpy().astype('<f4').tobytes())
        parts.append(m.bias.detach().numpy().astype('<f4').tobytes())
    tmp = path + '.tmp'
    with open(tmp, 'wb') as f:
        f.write(b''.join(parts))
    os.replace(tmp, path)   # the game never reads half a file


def read_rollout(path):
    with open(path, 'rb') as f:
        data = f.read()
    magic, version, steps, width = struct.unpack('<4i', data[:16])
    if magic != 0x3152414F or width != STEP:
        raise ValueError('not an Orbit rollout')
    return np.frombuffer(data[16:], dtype='<f4').reshape(steps, width)


def ppo_update(policy, value, opt, batch, epochs=4, minibatch=512, clip=0.2, gamma=0.99, lam=0.95, bc=None, bc_coef=0.0):
    """One PPO update. bc(n) -> (obs, actions) from the videos, if any: copying them is mixed in at bc_coef."""
    k = len(HEADS)
    obs = torch.tensor(batch[:, :OBS])
    act = torch.tensor(batch[:, OBS:OBS + k])
    old_logp = torch.tensor(batch[:, OBS + k])
    rew, done = batch[:, OBS + k + 1] * 0.2, batch[:, OBS + k + 2]   # smaller rewards keep the value estimates stable
    with torch.no_grad():
        v = value(obs).squeeze(1).numpy()
    # Generalised advantage estimation; the last step of a batch bootstraps from its own value.
    adv = np.zeros(len(batch), dtype=np.float32)
    last = 0.0
    for t in reversed(range(len(batch))):
        nv = v[t + 1] if t + 1 < len(batch) else v[t]
        nonterm = 1.0 - done[t]
        delta = rew[t] + gamma * nv * nonterm - v[t]
        last = delta + gamma * lam * nonterm * last
        adv[t] = last
    ret = torch.tensor(adv + v)
    adv_t = torch.tensor((adv - adv.mean()) / (adv.std() + 1e-8))
    stats = []
    for _ in range(epochs):
        for idx in torch.randperm(len(batch)).split(minibatch):
            logp, ent = policy.logp_entropy(obs[idx], act[idx])
            ratio = (logp - old_logp[idx]).exp()
            pg = -torch.min(ratio * adv_t[idx], ratio.clamp(1 - clip, 1 + clip) * adv_t[idx]).mean()
            vf = ((value(obs[idx]).squeeze(1) - ret[idx]) ** 2).mean()
            loss = pg + 0.5 * vf - 0.01 * ent.mean()
            ex = bc(256) if bc and bc_coef else None
            if ex is not None:
                bc_logp, _ = policy.logp_entropy(*ex)
                loss = loss - bc_coef * bc_logp.mean()
            opt.zero_grad()
            loss.backward()
            nn.utils.clip_grad_norm_(list(policy.parameters()) + list(value.parameters()), 0.5)
            opt.step()
            stats.append((pg.item(), vf.item(), ent.mean().item()))
    return np.mean(stats, axis=0)


def episode_stats(path):
    """Numbers for the AI page, from the fights the trainer's policy played in the arena."""
    eps = []
    if os.path.exists(path):
        with open(path, encoding='utf-8') as f:
            for line in f:
                try:
                    e = json.loads(line)
                    if e.get('mode') == 'train' and e.get('result') != 'gone':   # the opponent vanished: not a real fight
                        eps.append(e)
                except ValueError:
                    pass
    recent = eps[-100:]
    n = len(recent)
    wins = sum(e['result'] == 'win' for e in recent)
    swings = sum(e['swings'] for e in recent)
    hits = sum(e['hits'] for e in recent)
    crits = sum(e.get('crits', 0) for e in recent)
    reach = sum(e.get('reach', 0) * e['hits'] for e in recent)
    taken_hits = sum(e.get('hitsTaken', 0) for e in recent)
    dealt, taken = sum(e['dealt'] for e in recent), sum(e['taken'] for e in recent)
    win_rate = wins / n if n else 0.0
    accuracy = min(1.0, hits / swings) if swings else 0.0
    on_target = sum(e['onTarget'] for e in recent) / n if n else 0.0
    trade = hits / (hits + taken_hits) if hits + taken_hits else 0.0   # share of the hits traded that it landed
    return {
        'fights': len(eps),
        'wins': sum(e['result'] == 'win' for e in eps),
        'losses': sum(e['result'] == 'loss' for e in eps),
        'timeouts': sum(e['result'] == 'timeout' for e in eps),
        'winRate': round(win_rate, 3), 'accuracy': round(accuracy, 3), 'onTarget': round(on_target, 3),
        'avgDealt': round(sum(e['dealt'] for e in recent) / n, 2) if n else 0,
        'avgTaken': round(sum(e['taken'] for e in recent) / n, 2) if n else 0,
        'avgHits': round(hits / n, 1) if n else 0, 'avgHitsTaken': round(taken_hits / n, 1) if n else 0,
        'trade': round(trade, 3),
        'avgReach': round(reach / hits, 2) if hits else 0.0,   # blocks from eye to their hitbox on landed hits (3.0 is max)
        'critRate': round(min(1.0, crits / swings), 3) if swings else 0.0,   # share of its swings that were crits
        # "How well does it understand PvP yet": winning, and trading hits well. Aim is built in, so it isn't counted.
        'understanding': round(100 * (0.6 * win_rate + 0.4 * trade), 1),
    }


MOVES = ['forward/back', 'strafe', 'jump', 'sprint']


def study(policy, moves, epochs=2, beat=lambda: None, log=print):
    """Goes through every copyable move of every video (except the exam ones) epochs times: behaviour cloning of the
    movement heads, a pass at a time."""
    o, a = torch.from_numpy(moves[0]), torch.from_numpy(moves[1])
    opt = torch.optim.Adam(policy.parameters(), lr=1e-3)
    for e in range(epochs):
        perm, total = torch.randperm(len(o)), 0.0
        for s in range(0, len(o), 2048):
            i = perm[s:s + 2048]
            loss = -policy.logp_entropy(o[i], a[i])[0].mean()
            opt.zero_grad(); loss.backward(); opt.step()
            total += loss.item() * len(i)
            if s % (2048 * 50) == 0:
                beat()
        log(f'[study] pass {e + 1}/{epochs} through {len(o)} moves from the videos: loss {total / len(o):.3f}')


def exam_theory(policy, held):
    """The exam videos it never studied: how often its first choice is what the player really pressed, per movement
    key, next to always guessing the most common one (what a know-nothing would score)."""
    o, a = torch.from_numpy(held[0]), held[1]
    with torch.no_grad():
        out = policy.body(o).numpy()
    res, off = {}, 0
    for i, (name, n) in enumerate(zip(MOVES, HEADS)):
        truth = a[:, i].astype(int)
        res[name] = {'score': round(float((out[:, off:off + n].argmax(1) == truth).mean()), 3),
                     'guessing': round(float(np.bincount(truth, minlength=n).max() / len(truth)), 3)}
        off += n
    res['overall'] = round(float(np.mean([v['score'] for v in res.values()])), 3)
    res['moves'] = int(len(o))
    return res


def exam_practical(eps):
    """The practical exam's rounds (best moves only): wins, the hit trade and every technique's success rate."""
    s = lambda k: sum(e.get(k, 0) for e in eps)
    rate = lambda ok, tries: round(s(ok) / s(tries), 3) if s(tries) else None
    return {'rounds': len(eps), 'wins': sum(e['result'] == 'win' for e in eps),
            'trade': round(s('hits') / (s('hits') + s('hitsTaken')), 3) if s('hits') + s('hitsTaken') else 0,
            'hitsPerRound': round(s('hits') / len(eps), 1) if eps else 0,
            'crits': rate('crits', 'swings'), 'smashes': rate('smashes', 'smashTries'), 'stunSlams': rate('stunSlamsOk', 'stunSlams'),
            'pearlCatches': rate('pearlsOk', 'pearls'), 'lunges': rate('lungesOk', 'lunges'), 'webs': rate('websOk', 'webs')}


def main():
    d = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.expanduser('~'), '.orbit', 'ai')
    rollouts = os.path.join(d, 'rollouts')
    os.makedirs(rollouts, exist_ok=True)
    torch.set_num_threads(2)   # leave the CPU to the game
    policy, value = Policy(), value_net()
    opt = torch.optim.Adam(list(policy.parameters()) + list(value.parameters()), lr=3e-4)
    ckpt = os.path.join(d, 'checkpoint.pt')
    version, steps, started = 0, 0, time.time()
    if os.path.exists(ckpt):
        try:
            c = torch.load(ckpt, weights_only=False)
            policy.load_state_dict(c['policy']); value.load_state_dict(c['value']); opt.load_state_dict(c['opt'])
            version, steps = c['version'], c['steps']
        except (RuntimeError, KeyError) as e:   # a brain from an older layout: keep what fits, grow the rest
            policy, value = Policy(), value_net()
            if carry_over(c, policy, value):
                version, steps = c['version'], c['steps']
                print(f'[trainer] carried brain v{version} over to the new layout (new outputs start fresh)', flush=True)
            else:
                print('[trainer] old checkpoint does not fit this version, starting fresh:', str(e)[:120], flush=True)
            opt = torch.optim.Adam(list(policy.parameters()) + list(value.parameters()), lr=3e-4)
    write_policy(os.path.join(d, 'policy.bin'), policy, version)
    buffer, last_status, losses = [], 0.0, None
    watcher = video.Watcher(d, OBS)
    stop = os.path.join(d, 'stop')
    if os.path.exists(stop):
        os.remove(stop)
    print(f'[trainer] policy v{version}, {steps} steps so far; waiting for fights in {rollouts}', flush=True)
    while not os.path.exists(stop):
        for f in sorted(glob.glob(os.path.join(rollouts, '*.bin'))):
            try:
                buffer.append(read_rollout(f))
            except (OSError, ValueError) as e:
                print('[trainer] skipped', f, e, flush=True)
            os.remove(f)
        if sum(len(b) for b in buffer) >= BATCH:
            batch = np.concatenate(buffer)
            buffer = []
            # Videos weigh most while it's new, fading over its first ~200k decisions (about 11 hours of fighting) to a
            # floor that keeps it imitating the pros (their focus videos are half of every batch); its fights decide the rest.
            losses = ppo_update(policy, value, opt, batch, bc=watcher.batch, bc_coef=0.5 * max(BC_FLOOR, 1 - steps / BC_STEPS))
            steps += len(batch)
            version += 1
            write_policy(os.path.join(d, 'policy.bin'), policy, version)
            torch.save({'policy': policy.state_dict(), 'value': value.state_dict(), 'opt': opt.state_dict(),
                        'version': version, 'steps': steps}, ckpt)
            print(f'[trainer] v{version}: {steps} steps, policy {losses[0]:.3f} value {losses[1]:.3f} entropy {losses[2]:.2f}', flush=True)
        # The game counts the trainer alive while status.json is fresh; long video reading keeps touching it.
        status_path = os.path.join(d, 'status.json')
        watcher.step(lambda l: print(l, flush=True), lambda: os.path.exists(status_path) and os.utime(status_path))
        # Study + exam (<dir>/study): every video twice, the theory exam, then 20 practical rounds (<dir>/exam, which the
        # game sees: best moves only, no exploring).
        exam_path, exam_json = os.path.join(d, 'exam'), os.path.join(d, 'exam.json')
        # The study file may list YouTube ids: only those videos, twice (the exam still uses the usual held-out ones).
        study_path = os.path.join(d, 'study')
        if os.path.exists(study_path) and watcher.examples is not None:
            with open(study_path, encoding='utf-8') as f:
                ids = f.read().split()
            os.remove(study_path)
            every, _, held = watcher.examples
            if ids:
                picked = video.examples(d, OBS, only=ids)
                print(f'[study] {len(ids)} chosen videos', flush=True)
                every = picked[0] if picked else every
            study(policy, every, 2, lambda: os.path.exists(status_path) and os.utime(status_path), lambda l: print(l, flush=True))
            version += 1
            write_policy(os.path.join(d, 'policy.bin'), policy, version)
            theory = exam_theory(policy, held) if held is not None else None
            print('[exam] theory:', json.dumps(theory), flush=True)
            with open(exam_json, 'w', encoding='utf-8') as f:
                json.dump({'theory': theory, 'practical': None, 'started': int(time.time() * 1000)}, f)
            with open(exam_path, 'w') as f:
                f.write(str(int(time.time() * 1000)))
        if os.path.exists(exam_path):
            try:
                with open(exam_path) as f:
                    since_ms = int(f.read().strip() or 0)
                with open(os.path.join(d, 'episodes.jsonl'), encoding='utf-8') as f:
                    rounds = [e for e in map(json.loads, f) if e.get('mode') == 'exam' and e['end'] >= since_ms]
                if len(rounds) >= 20:
                    ex = json.load(open(exam_json, encoding='utf-8'))
                    ex['practical'] = exam_practical(rounds[:20])
                    with open(exam_json, 'w', encoding='utf-8') as f:
                        json.dump(ex, f)
                    os.remove(exam_path)
                    print('[exam] practical:', json.dumps(ex['practical']), flush=True)
            except (OSError, ValueError, KeyError) as e:
                print('[exam] could not grade:', e, flush=True)
        if time.time() - last_status > 2:
            last_status = time.time()
            status = {'phase': 'training' if buffer or version else 'waiting', 'version': version, 'steps': steps,
                      'target': TARGET_STEPS, 'updated': int(time.time() * 1000), 'uptimeSec': int(time.time() - started),
                      **episode_stats(os.path.join(d, 'episodes.jsonl')), 'video': watcher.info,
                      'exam': json.load(open(os.path.join(d, 'exam.json'), encoding='utf-8')) if os.path.exists(os.path.join(d, 'exam.json')) else None,
                      'examRunning': os.path.exists(os.path.join(d, 'exam'))}
            with open(os.path.join(d, 'status.json.tmp'), 'w', encoding='utf-8') as f:
                json.dump(status, f)
            os.replace(os.path.join(d, 'status.json.tmp'), os.path.join(d, 'status.json'))
        time.sleep(0.5)
    print('[trainer] stopped', flush=True)


if __name__ == '__main__':
    try:
        main()
    except KeyboardInterrupt:
        pass
    sys.stdout.flush()
    # ROCm on Windows can hang in its DLL shutdown even under os._exit (it has spun a core for hours): end the
    # process without running that shutdown.
    if os.name == 'nt':
        import ctypes
        k = ctypes.windll.kernel32
        k.GetCurrentProcess.restype = ctypes.c_void_p      # the handle is -1: as a default 32-bit int the call silently fails
        k.TerminateProcess.argtypes = [ctypes.c_void_p, ctypes.c_uint]
        k.TerminateProcess(k.GetCurrentProcess(), 0)
    os._exit(0)
