"""
Orbit AI video learning: it watches PvP videos and copies how the players move, the way OpenAI's VPT
learned Minecraft from YouTube, scaled down to one PC.

1. The reader practises on the AI's own fights. While it trains, the game records what it sees
   (<dir>/frames/*.bin, written by AiFrames.java: 128x72 grey frames, 20 a second) with what it really
   did. From a few frames around a moment the reader (an inverse dynamics model, a small CNN on the GPU)
   learns to tell which keys were held, whether it swung, jumped, landed, got hit, how the camera turned.
2. It reads the videos you added (<dir>/videos/*.frames, the same 128x72 grey 20 fps, made by Orbit with
   ffmpeg) and writes down frame by frame what the player in the video was doing (<video>.labels.npz).
3. Those moves become behaviour-cloning examples, mixed into every PPO update (trainer.py): the policy is
   nudged toward how the players in the videos move around their hits (sprinting in, S-taps, crit jumps,
   strafes). Fighting still decides; the videos are a prior, and it fades as the AI gets experienced.
   A video with a <video>.focus file next to it gets full concentration: half of every batch of examples
   comes from focus videos, however many others there are.

A video can't show the exact geometry the policy sees (where the opponent is, how fast), so video examples
fill those inputs with a typical close fight, jittered, and teach from what the reader can see: the
player's own keys, jumps, swings and hits taken, and the rhythm between them.
"""
import glob
import os
import struct
import time
import zlib

import numpy as np
import torch
import torch.nn as nn

# AMD (ROCm): skip MIOpen, whose first run compiles kernels for many minutes; PyTorch's own GEMM convolutions
# need no compiling and are plenty fast for this small reader.
torch.backends.cudnn.enabled = False
import torch.nn.functional as F

W, H = 128, 72
PAST, K = 3, 8                  # frames per look: t-3 .. t+4 (the keys at t show in the frames after it)
MAGIC = 0x3152464F              # 'OFR1', AiFrames.java
HEADS = {'fb': 3, 'strafe': 3, 'jump': 2, 'sprint': 2, 'swing': 2, 'ground': 2, 'hit': 2}
TRAIN_MINUTES = 45              # newest own-fight footage kept in memory for practice
EVERY_SEC = 600                 # practise and re-read the videos at most every 10 minutes
PRACTICE_SEC = 90               # GPU time per practice session


# ---------------------------------------------------------------- data
def read_frames(path, obs):
    """One AiFrames file: ticks (n,), labels (n, obs + 7), frames (n, H, W) uint8."""
    with open(path, 'rb') as f:
        data = f.read()
    magic, _, n, w, h, lw = struct.unpack('<6i', data[:24])
    if magic != MAGIC or (w, h) != (W, H) or lw != obs + 7:
        raise ValueError('not an Orbit frames file for this version')
    rec = np.frombuffer(data, np.uint8, n * (4 + lw * 4 + w * h), 24).reshape(n, -1)
    ticks = rec[:, :4].copy().view('<i4').ravel()
    labels = rec[:, 4:4 + lw * 4].copy().view('<f4').reshape(n, lw)
    return ticks, labels, rec[:, 4 + lw * 4:].reshape(n, h, w)


def targets(labels, obs):
    """What the reader should say for each tick, from what the AI really did (see AiFrames / Ai.act)."""
    return {
        'fb': labels[:, obs].astype(np.int64), 'strafe': labels[:, obs + 1].astype(np.int64),
        'jump': labels[:, obs + 2].astype(np.int64), 'sprint': labels[:, obs + 3].astype(np.int64),
        'swing': labels[:, obs + 4].astype(np.int64), 'ground': (labels[:, 14] > 0.5).astype(np.int64),
        'hit': (labels[:, 19] >= 0.85).astype(np.int64),   # its hurt flash just started: it got hit
    }, labels[:, obs + 5:obs + 7]


def windows(ticks):
    """Indices t whose K-frame window (t-PAST .. t+K-PAST-1) is one unbroken stretch of ticks."""
    ok = np.diff(ticks) == 1
    run = np.concatenate([[0], np.cumsum(~ok)])   # same number = same stretch
    t = np.arange(PAST, len(ticks) - (K - PAST - 1))
    return t[run[t - PAST] == run[t + K - PAST - 1]] if len(t) else t


def stack(frames, idx):
    return np.stack([frames[i - PAST:i - PAST + K] for i in idx])   # (B, K, H, W)


# ---------------------------------------------------------------- the reader
class Reader(nn.Module):
    def __init__(self):
        super().__init__()
        c = [K, 32, 64, 96, 128]
        layers = []
        for i in range(4):
            layers += [nn.Conv2d(c[i], c[i + 1], 3, 2, 1), nn.BatchNorm2d(c[i + 1]), nn.ReLU()]
        self.conv = nn.Sequential(*layers)                     # 72x128 -> 5x8
        self.fc = nn.Sequential(nn.Flatten(), nn.Linear(128 * 5 * 8, 256), nn.ReLU())
        self.heads = nn.ModuleDict({k: nn.Linear(256, n) for k, n in HEADS.items()})
        self.camera = nn.Linear(256, 2)

    def forward(self, x):
        z = self.fc(self.conv(x.float() / 255 - 0.5))
        return {k: h(z) for k, h in self.heads.items()}, self.camera(z)


def augment(x, y, cam):
    """Make own-fight footage look more like YouTube: other brightness, contrast, blur, noise, a small shift,
    and mirroring (which swaps A/D and the camera's turn)."""
    b = x.shape[0]
    x = x.float()
    x = (x - 128) * torch.empty(b, 1, 1, 1, device=x.device).uniform_(0.7, 1.3) + 128 + torch.empty(b, 1, 1, 1, device=x.device).uniform_(-30, 30)
    if torch.rand(()) < 0.5:
        x = F.avg_pool2d(x, 3, 1, 1)
    x = x + torch.randn_like(x) * 4
    dx, dy = np.random.randint(-4, 5), np.random.randint(-3, 4)
    x = torch.roll(x, (dy, dx), (2, 3))
    flip = torch.rand(b, device=x.device) < 0.5
    x[flip] = x[flip].flip(3)
    st = y['strafe'].clone()
    a, d_ = flip & (st == 1), flip & (st == 2)
    st[a], st[d_] = 2, 1
    y = {**y, 'strafe': st}
    cam = cam.clone()
    cam[flip, 0] = -cam[flip, 0]
    return x.clamp(0, 255), y, cam


def load_practice(d, obs, minutes=TRAIN_MINUTES):
    files = sorted(glob.glob(os.path.join(d, 'frames', '*.bin')))
    data, total = [], 0
    for f in reversed(files):
        try:
            ticks, labels, frames = read_frames(f, obs)
        except (OSError, ValueError):
            continue
        data.append((ticks, labels, frames))
        total += len(ticks)
        if total >= minutes * 60 * 20:
            break
    return data[::-1], total / 20 / 60


def practice(d, obs, device, seconds=PRACTICE_SEC, beat=lambda: None):
    """Trains the reader on the AI's own recorded fights for a while; returns its score on unseen ones."""
    data, minutes = load_practice(d, obs)
    if len(data) < 3:
        return None
    val, train = data[-max(1, len(data) // 10):], data[:-max(1, len(data) // 10)]   # the newest files are the test
    def pool(parts):
        idx = [(p, t) for p, (ticks, _, _) in enumerate(parts) for t in windows(ticks)]
        return idx
    tr, va = pool(train), pool(val)
    if len(tr) < 500 or len(va) < 100:
        return None
    ys = [targets(l, obs) for _, l, _ in train]
    # Rare moments (swings, hits, jumps) count more, or it would learn to always say "no".
    weights = {}
    for k, n in HEADS.items():
        counts = np.bincount(np.concatenate([y[0][k] for y in ys]), minlength=n) + 1
        weights[k] = torch.tensor((counts.sum() / counts) ** 0.5, dtype=torch.float32, device=device)
    path = os.path.join(d, 'reader.pt')
    model, version = Reader().to(device), 0
    if os.path.exists(path):
        try:
            c = torch.load(path, map_location=device, weights_only=False)
            model.load_state_dict(c['model']); version = c['version']
        except (RuntimeError, KeyError):
            pass
    opt = torch.optim.Adam(model.parameters(), lr=3e-4)

    def batch(parts, idx, ysrc, pick):
        xs, yb, cb = [], {k: [] for k in HEADS}, []
        for i in pick:
            p, t = idx[i]
            ticks, labels, frames = parts[p]
            xs.append(frames[t - PAST:t - PAST + K])
            y, cam = ysrc[p]
            for k in HEADS:
                yb[k].append(y[k][t])
            cb.append(cam[t])
        x = torch.from_numpy(np.stack(xs)).to(device)
        return x, {k: torch.tensor(np.array(v), device=device) for k, v in yb.items()}, torch.tensor(np.array(cb), device=device)

    model.train()
    end = time.time() + seconds
    while time.time() < end:
        beat()
        x, y, cam = batch(train, tr, ys, np.random.randint(0, len(tr), 128))
        x, y, cam = augment(x, y, cam)
        out, pcam = model(x)
        loss = sum(F.cross_entropy(out[k], y[k], weight=weights[k]) for k in HEADS) + F.mse_loss(pcam, cam) * 4
        opt.zero_grad(); loss.backward(); opt.step()

    # Score on unseen fights: balanced accuracy (each class counts the same) of the moves it copies.
    model.eval()
    yv = [targets(l, obs) for _, l, _ in val]
    hits = {k: np.zeros((HEADS[k], 2)) for k in HEADS}
    with torch.no_grad():
        for s in range(0, min(len(va), 4000), 256):
            pick = np.arange(s, min(s + 256, len(va)))
            x, y, _ = batch(val, va, yv, pick)
            out, _ = model(x)
            for k in HEADS:
                p, t = out[k].argmax(1).cpu().numpy(), y[k].cpu().numpy()
                for c in range(HEADS[k]):
                    m = t == c
                    hits[k][c] += ((p[m] == c).sum(), m.sum())
    acc = {k: float(np.mean([h[0] / h[1] for h in hits[k] if h[1] > 0])) for k in HEADS}
    version += 1
    torch.save({'model': model.state_dict(), 'version': version, 'accuracy': acc, 'minutes': minutes}, path)
    return {'version': version, 'accuracy': acc, 'minutes': minutes}


# ---------------------------------------------------------------- reading videos
def read_videos(d, device, version, relabel=True, beat=lambda: None):
    """Labels every video not read yet and, with relabel, every video read by an older reader."""
    path = os.path.join(d, 'reader.pt')
    if not os.path.exists(path):
        return 0
    c = torch.load(path, map_location=device, weights_only=False)
    model = Reader().to(device)
    model.load_state_dict(c['model']); model.eval()
    done = 0
    for meta in glob.glob(os.path.join(d, 'videos', '*.json')):
        video = meta[:-5]
        out = video + '.labels.npz'
        if os.path.exists(out):
            if not relabel:
                continue
            try:
                if int(np.load(out)['reader']) == version:
                    continue
            except (OSError, KeyError, ValueError):
                pass
        frames_path = video + '.frames'
        if not os.path.exists(frames_path):
            continue
        frames = np.fromfile(frames_path, np.uint8)
        frames = frames[:len(frames) // (W * H) * W * H].reshape(-1, H, W)
        n = len(frames)
        probs = {k: np.zeros((n, v), np.float16) for k, v in HEADS.items()}
        cam = np.zeros((n, 2), np.float16)
        idx = np.arange(PAST, n - (K - PAST - 1))
        with torch.no_grad():
            for s in range(0, len(idx), 512):
                beat()
                pick = idx[s:s + 512]
                o, pc = model(torch.from_numpy(stack(frames, pick)).to(device))
                for k in HEADS:
                    probs[k][pick] = F.softmax(o[k].float(), 1).cpu().numpy()
                cam[pick] = pc.float().cpu().numpy()
        np.savez_compressed(out, reader=version, camera=cam, **probs)
        done += 1
    return done


# ---------------------------------------------------------------- examples for the policy
def exam_video(path, count):
    """One video in ten (by a fixed hash of its name, once there are 10+) is kept for exams: never studied or copied."""
    return count >= 10 and zlib.crc32(os.path.basename(path).encode()) % 10 == 0


def examples(d, obs, rng=np.random, only=None):
    """Behaviour-cloning examples for fight moments: ((obs, actions) from every read video, the same from focus
    videos only or None, the same from the exam videos or None), or None before any video is read. only: YouTube ids
    to take (all of them, none held out for the exam)."""
    every, focus, held = [], [], []
    files = glob.glob(os.path.join(d, 'videos', '*.labels.npz'))
    if only:
        files = [f for f in files if any(f'[{i}]' in f for i in only)]
    for f in files:
        try:
            z = np.load(f)
            p = {k: z[k].astype(np.float32) for k in HEADS}
        except (OSError, KeyError, ValueError):
            continue
        ex = video_examples(p, obs, rng)
        if not only and exam_video(f, len(files)):
            held.append(ex)
            continue
        every.append(ex)
        if os.path.exists(f[:-len('.labels.npz')] + '.focus'):
            focus.append(ex)
    cat = lambda parts: (np.concatenate([o for o, _ in parts]), np.concatenate([a for _, a in parts])) if parts else None
    return (cat(every), cat(focus), cat(held)) if every else None


def since(events):
    """Ticks since the last True (99 before the first)."""
    out, last = np.zeros(len(events), np.float32), -99
    for i, e in enumerate(events):
        if e:
            last = i
        out[i] = i - last
    return out


def video_examples(p, obs, rng=np.random):
    """Turns one video's read moves into policy inputs and actions (see Ai.observe for the layout)."""
    fb, st, jump, sprint = (p[k].argmax(1) for k in ('fb', 'strafe', 'jump', 'sprint'))
    swing = p['swing'][:, 1] > 0.5
    ground, hit = p['ground'][:, 1] > 0.5, p['hit'][:, 1] > 0.5
    hit = hit & ~np.concatenate([[False], hit[:-1]])            # the start of each hurt flash
    n = len(fb)
    s_sw, s_hit = since(swing), since(hit)
    x = np.zeros((n, obs), np.float32)
    # The opponent: a typical close fight (about 3 blocks ahead, facing us), jittered. Videos can't show more.
    x[:, 0] = x[:, 3] = 3 / 8
    x[:, 13] = x[:, 16] = x[:, 17] = x[:, 21] = x[:, 26] = x[:, 28] = 1
    geo = [0, 1, 2, 3, 4, 5, 6, 10, 11, 12, 13, 16, 17]
    x[:, geo] += rng.normal(0, 0.1, (n, len(geo))).astype(np.float32)
    # The player's own movement, from the keys the reader saw.
    speed = np.where(sprint == 1, 0.28, 0.215)
    x[:, 7] = np.where(fb == 1, speed, np.where(fb == 2, -0.215, 0)) * 2
    x[:, 8] = np.where(st == 1, -0.2, np.where(st == 2, 0.2, 0)) * 2   # A goes left, D right
    x[:, 14], x[:, 15] = ground, sprint
    x[:, 18] = np.minimum(1, (s_sw + 0.5) / 12.5)              # cooldown: a sword recharges in 12.5 ticks
    x[:, 19] = np.maximum(0, 10 - s_hit) / 10                   # its hurt flash
    x[:, 20] = np.maximum(0, 10 - s_sw) / 10                    # theirs (a swing in a fight usually lands)
    prev = lambda a: np.concatenate([[0], a[:-1]])
    x[:, 22] = np.where(prev(fb) == 1, 1, np.where(prev(fb) == 2, -1, 0))
    x[:, 23] = np.where(prev(st) == 1, 1, np.where(prev(st) == 2, -1, 0))
    x[:, 24], x[:, 25] = prev(jump), prev(sprint)
    x[:, 30], x[:, 31] = np.minimum(1, s_sw / 20), np.minimum(1, s_hit / 20)
    act = np.stack([fb, st, jump, sprint], 1).astype(np.float32)
    # Only fight moments: within 30 ticks (1.5 s) of a swing.
    near = np.convolve(swing.astype(np.float32), np.ones(61), 'same') > 0
    return x[near], act[near]


# ---------------------------------------------------------------- the trainer's hook
class Watcher:
    """Called from the trainer's loop: every 10 minutes it practises the reader on new footage, re-reads the
    videos and rebuilds the examples. Everything it knows goes into status['video'] for the AI page."""
    def __init__(self, d, obs):
        self.d, self.obs = d, obs
        self.device = torch.device('cuda' if torch.cuda.is_available() else 'cpu')
        self.last, self.seen, self.examples, self.relabeled = 0.0, 0, None, 0.0
        self.info = {'readerVersion': 0, 'readerAccuracy': 0.0, 'practiceMinutes': 0.0, 'watchedMinutes': 0.0, 'examples': 0}
        path = os.path.join(d, 'reader.pt')
        if os.path.exists(path):
            try:
                c = torch.load(path, map_location='cpu', weights_only=False)
                self.info.update(readerVersion=c['version'], readerAccuracy=round(float(np.mean(list(c['accuracy'].values()))), 3),
                                 practiceMinutes=round(c['minutes'], 1))
            except (RuntimeError, KeyError, OSError):
                pass
        self._rebuild()

    def _rebuild(self):
        ex = examples(self.d, self.obs)
        self.examples = ex
        self.info['examples'] = 0 if ex is None else len(ex[0][0])
        watched = 0.0
        for f in glob.glob(os.path.join(self.d, 'videos', '*.labels.npz')):
            try:
                watched += len(np.load(f)['fb']) / 20 / 60
            except (OSError, KeyError, ValueError):
                pass
        self.info['watchedMinutes'] = round(watched, 1)

    def step(self, log, beat=lambda: None):
        """beat() is called all along: reading hours of video takes minutes, and the game must see the trainer is alive."""
        now = time.time()
        frames = glob.glob(os.path.join(self.d, 'frames', '*.bin'))
        videos = [v for v in glob.glob(os.path.join(self.d, 'videos', '*.json')) if not os.path.exists(v[:-5] + '.labels.npz')]
        if now - self.last < EVERY_SEC or (len(frames) == self.seen and not videos):
            return
        self.last, self.seen = now, len(frames)
        r = practice(self.d, self.obs, self.device, beat=beat)
        if r:
            acc = float(np.mean(list(r['accuracy'].values())))
            self.info.update(readerVersion=r['version'], readerAccuracy=round(acc, 3), practiceMinutes=round(r['minutes'], 1))
            log(f"[video] reader v{r['version']}: {acc:.0%} right on unseen fights ({r['minutes']:.0f} min of practice) "
                + ' '.join(f'{k} {v:.0%}' for k, v in r['accuracy'].items()))
        relabel = now - self.relabeled > 6 * 3600   # the whole library with the newer reader: every 6 h (it's tens of hours of video)
        if relabel:
            self.relabeled = now
        n = read_videos(self.d, self.device, self.info['readerVersion'], relabel, beat)
        if n:
            log(f'[video] read {n} video(s)')
        self._rebuild()

    def batch(self, size, rng=np.random):
        if self.examples is None:
            return None
        every, focus, _ = self.examples
        pools = [(every, size)] if focus is None else [(focus, size // 2), (every, size - size // 2)]
        o = np.concatenate([p[0][rng.randint(0, len(p[0]), n)] for p, n in pools])
        a = np.concatenate([p[1][rng.randint(0, len(p[1]), n)] for p, n in pools])
        return torch.from_numpy(o), torch.from_numpy(a)
