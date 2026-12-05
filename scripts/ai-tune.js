'use strict';
// What: Overnight practice for the Orbit AI sword brain: games of the AI (account OrbitAI) against Kylaz at HT1 in a
//   copy of the Diamond SMP Trainer world, Sword and modern UHC rounds in turn. Each game tries one variant of the
//   brain's numbers (agent Tune.java: crit/jump-reset/tap rates, spacing, shield...), scored on hit share and wins;
//   a better variant becomes the best and is written to config/orbit/ai.properties tune= (his F8 uses it).
//   node scripts/ai-tune.js [hours=10] [minutesPerGame=8]
// Why: the sword brain is rules, not the network: the numbers are what training can improve.
// Safety: never runs while the user's own Minecraft is open (a javaw without -Dorbit.test.*); if he opens it mid-game
//   the test game is killed at once and the tuner waits. Singleplayer world copy only; vanilla rules in the agent.
// Log: ~/.orbit/ai-tune/tune-log.txt (one line per game), best.json.
const fs = require('fs');
const path = require('path');
const os = require('os');
const { spawn, execFileSync } = require('child_process');

const HOURS = +process.argv[2] || 10, MIN = +process.argv[3] || 8, KIT = process.argv[4] || 'sword', SHOW = process.argv[5] === 'show';   // kit: sword | uhc; show: a visible window to watch
const HOME = os.homedir(), ORBIT = path.join(HOME, '.orbit');
const DIR = path.join(ORBIT, 'ai-tune'), LOG = path.join(DIR, 'tune-log.txt'), BEST = path.join(DIR, (process.argv[4] || 'sword') === 'uhc' ? 'best-uhc.json' : 'best.json');
const AIDIR = path.join(ORBIT, 'ai');   // his AI page reads this folder: the tuner's fights show there live
const EP = path.join(AIDIR, 'episodes.jsonl'), PROPS = path.join(DIR, 'tune.properties'), CAND = path.join(DIR, 'candidates.json');
const USER_PROPS = path.join(ORBIT, 'instance', 'config', 'orbit', 'ai.properties');
const WORLD = 'Diamond SMP Trainer AI';
fs.mkdirSync(DIR, { recursive: true });

// The trainer world's own round start: Kylaz at the ladder's tier (7 HT2 .. 9 HT1), Sword mode; mode.2 adds the modern
// UHC kit. Both get Resistance II after the kit (longer rounds, more hits to learn from per round).
function writeProps(tier) {
  const start = `gamerule sendCommandFeedback false; scoreboard players set #res tr ${KIT === 'uhc' ? 3 : 5}; scoreboard players set #tier tr ${tier}; function trainer:params; schedule function trainer:start 50t; schedule function trainer:ai_res 100t; schedule function trainer:ai_res 200t`;
  fs.writeFileSync(PROPS, [
    '# written by scripts/ai-tune.js: the tuner games only (-Dorbit.ai.props)',
    'servers=',
    'rotate.minutes=4',
    `mode.1=scoreboard players set #mode tr 1; scoreboard players set #uhc tr ${KIT === 'uhc' ? 1 : 0}`,
    `refill=function trainer:ai_res${KIT === 'uhc' ? '; function trainer:kit_uhc' : ''}`,   // UHC: the kit topped up every 30 s (nobody dies, so it never resets)   // Resistance VI again every 30 s (the bot's kit load clears its effects)
    'restart=' + start, ''].join('\n'));
}

// What it searches: [min, max, step]
const SPACE = {
  crit: [60, 100, 5], jr: [60, 100, 5], stap: [0, 50, 5], wtap: [20, 80, 5], spLo: [2.3, 2.9, 0.05], spHi: [2.9, 3.5, 0.05],
  stapClose: [20, 90, 10], shield: [20, 95, 5], web: [20, 80, 10], hold: [0, 1, 1], comboWater: [1, 4, 1], lava: [0, 1, 1], lead: [0, 6, 1], strafeSmart: [30, 100, 10], critGap: [-2, 6, 1], jr: [30, 95, 5], delayHit: [0, 70, 10], charge: [0.75, 1.0, 0.05], strafeLen: [2, 10, 1], hop: [0, 15, 3], aim: [0.4, 0.85, 0.05], turn: [14, 40, 2],
};
const DEFAULT = { crit: 95, jr: 95, stap: 35, wtap: 50, spLo: 2.75, spHi: 3.05, stapClose: 60, shield: 65, web: 55, hold: 1, comboWater: 2, lava: 1, lead: 3, aim: 0.62, turn: 26, strafeSmart: 70, critGap: 3, strafeLen: 7, hop: 0 };

const log = s => { const l = `${new Date().toISOString().slice(0, 16)} ${s}`; console.log(l); fs.appendFileSync(LOG, l + '\n'); };
const tuneStr = p => Object.entries(p).filter(([, v]) => Number.isFinite(+v) && v !== null).map(([k, v]) => `${k}=${+(+v).toFixed(2)}`).join(',');
const sleep = ms => new Promise(r => setTimeout(r, ms));

function userGameOpen() {
  try {
    const out = execFileSync('powershell', ['-NoProfile', '-Command',
      "@(Get-CimInstance Win32_Process -Filter \"Name='javaw.exe' or Name='java.exe'\" | Where-Object { $_.CommandLine -match 'net.fabricmc|minecraft' -and $_.CommandLine -notmatch 'orbit.test|orbit.bench' }).Count"],
      { encoding: 'utf8', windowsHide: true });
    return +out.trim() > 0;
  } catch { return true; }   // can't tell: assume he's playing
}

function play(tune) {
  return new Promise(resolve => {
    const from = fs.existsSync(EP) ? fs.statSync(EP).size : 0;
    // a snapshot of the newest agent build for this game (rebuilding while a game runs would hit a locked jar)
    const snap = path.join(DIR, 'agent-snapshot.jar');
    try { fs.copyFileSync(path.join(__dirname, '..', 'agent', 'stutter-agent.jar'), snap); } catch {}
    const env = { ...process.env, ORBIT_AGENT_JAR: snap, ORBIT_TEST_AI: '1', ORBIT_TEST_NAME: 'OrbitAI', ...(SHOW ? { ORBIT_TEST_SHOW: '1' } : {}), ORBIT_TEST_HOLD: String(MIN * 60),
      ORBIT_TEST_JVM: `-Dorbit.test.tuner=true -Dorbit.ai.auto=true "-Dorbit.ai.dir=${AIDIR}" "-Dorbit.ai.props=${PROPS}" -Dorbit.ai.tune=${tuneStr(tune)}` };
    const child = spawn(process.execPath, [path.join(__dirname, 'test-launch.js'), 'opengl', String(MIN * 60 + 180), WORLD],
      { cwd: path.join(__dirname, '..'), env, windowsHide: true });
    let out = '';
    child.stdout.on('data', d => { out += d; if (out.length > 200000) out = out.slice(-100000); });
    const guard = setInterval(() => { if (userGameOpen()) { log('his game opened: test game stopped'); child.kill(); } }, 15000);
    child.on('exit', () => {
      clearInterval(guard);
      let lines = [];
      try { const b = fs.readFileSync(EP); lines = b.slice(from).toString().split('\n').filter(Boolean).map(l => { try { return JSON.parse(l); } catch { return null; } }).filter(Boolean); } catch {}
      resolve({ lines, joined: /joined the game/.test(out) });
    });
  });
}

function score(lines) {
  let hits = 0, taken = 0, wins = 0, losses = 0, swings = 0, crits = 0, reach = 0, rh = 0;
  for (const e of lines) {
    hits += e.hits; taken += e.hitsTaken; swings += e.swings; crits += e.crits;
    if (e.hits) { reach += e.reach * e.hits; rh += e.hits; }
    if (e.result === 'win') wins++; else if (e.result === 'loss') losses++;
  }
  const share = hits + taken ? hits / (hits + taken) : 0;
  // each 30 s round won or lost on hits (with Resistance nobody dies, so kills can't decide it)
  const rw = lines.filter(e => e.hits > e.hitsTaken).length, rl = lines.filter(e => e.hits < e.hitsTaken).length, rounds = lines.length;
  // crits count too: a crit is 1.5x damage in a real fight (Resistance hides damage here, so hit share alone would
  // teach it to skip crit jumps)
  return { s: share + (rounds ? 0.1 * (rw - rl) / rounds : 0) + 0.15 * (hits ? crits / hits : 0), share, wins, losses, hits, taken,
    acc: swings ? hits / swings : 0, crit: hits ? crits / hits : 0, reach: rh ? reach / rh : 0, n: lines.length };
}

// The coach: what it did this game, and which techniques show up more in the rounds it won on hits than the ones it lost.
function coach(lines) {
  if (!lines.length) return;
  const keys = ['flyouts', 'deflects', 'lunges', 'delayed', 'jumpResets', 'crits', 'stuns', 'combo'];
  const sum = k => lines.reduce((a, e) => a + (e[k] || 0), 0);
  const won = lines.filter(e => e.hits > e.hitsTaken), lost = lines.filter(e => e.hits < e.hitsTaken);
  const avg = (L, k) => L.length ? L.reduce((a, e) => a + (e[k] || 0), 0) / L.length : 0;
  const per = keys.map(k => `${k} ${(sum(k) / lines.length).toFixed(1)}`).join(', ');
  const tips = keys.filter(k => won.length >= 2 && lost.length >= 2).map(k => [k, avg(won, k) - avg(lost, k)])
    .filter(([, d]) => Math.abs(d) >= 0.5).sort((a, b) => Math.abs(b[1]) - Math.abs(a[1]))
    .map(([k, d]) => `${k} ${d > 0 ? 'more' : 'fewer'} in won rounds (${d > 0 ? '+' : ''}${d.toFixed(1)}/round)`);
  const line = `COACH per round: ${per} | won ${won.length} lost ${lost.length}${tips.length ? ' | ' + tips.join('; ') : ''}`;
  log(line);
  fs.appendFileSync(path.join(DIR, 'coach.txt'), `${new Date().toISOString().slice(0, 16)} ${line}
`);
}

function mutate(p) {
  const q = { ...p }, keys = Object.keys(SPACE);
  for (let n = 0; n < (Math.random() < 0.3 ? 2 : 1); n++) {
    const k = keys[Math.floor(Math.random() * keys.length)], [lo, hi, st] = SPACE[k];
    const cur = Number.isFinite(+q[k]) ? +q[k] : DEFAULT[k];   // a knob the best doesn't list yet starts from its default (was NaN)
    q[k] = Math.min(hi, Math.max(lo, cur + st * (Math.random() < 0.5 ? -1 : 1) * (1 + Math.floor(Math.random() * 2))));
  }
  return q;
}

function writeUserTune(p) {
  try {
    let t = fs.existsSync(USER_PROPS) ? fs.readFileSync(USER_PROPS, 'utf8') : '';
    const line = `tune=${tuneStr(p)}`;
    t = /^tune=.*$/m.test(t) ? t.replace(/^tune=.*$/m, line) : t.replace(/\s*$/, '\n#\n# tune: the sword brain\'s numbers, the best the overnight tuner found (scripts/ai-tune.js)\n' + line + '\n');
    fs.writeFileSync(USER_PROPS, t);
  } catch (e) { log('could not write ai.properties: ' + e.message); }
}

// Keep the PC awake while it trains (the monitor may still turn off): a hidden PowerShell holds Windows'
// SetThreadExecutionState(ES_CONTINUOUS | ES_SYSTEM_REQUIRED) until this tuner exits. No power setting is changed:
// the request ends with the process, like a video player's.
function keepAwake() {
  const ps = `Add-Type -Name P -Namespace W -MemberDefinition '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint f);'; ` +
    `[W.P]::SetThreadExecutionState([uint32]2147483649) | Out-Null; try { Wait-Process -Id ${process.pid} } catch {}; [W.P]::SetThreadExecutionState([uint32]2147483648) | Out-Null`;
  const enc = Buffer.from(ps, 'utf16le').toString('base64');
  const k = spawn('powershell', ['-NoProfile', '-NonInteractive', '-EncodedCommand', enc], { windowsHide: true, stdio: 'ignore' });
  k.on('exit', c => log(`keep-awake helper exited (${c}); restarting it`) || setTimeout(keepAwake, 60e3));
}

(async () => {
  keepAwake();
  const end = Date.now() + HOURS * 3600e3;
  let best = fs.existsSync(BEST) ? JSON.parse(fs.readFileSync(BEST, 'utf8')) : { tune: DEFAULT, runs: [] };
  const avg = b => b.runs.length ? b.runs.reduce((a, r) => a + r, 0) / b.runs.length : -1;
  log(`tuner start: ${HOURS} h, ${MIN} min games, best ${tuneStr(best.tune)} (avg ${avg(best).toFixed(3)} over ${best.runs.length})`);
  let game = 0, pending = null;
  best.tier = +(process.argv[6] || 9);   // argv[6]: bot tier 0 LT5 .. 6 LT2 .. 9 HT1. his call: Sword vs HT1 only, both on Resistance VI (nobody dies, endless trades)
  while (Date.now() < end) {
    writeProps(best.tier);
    if (userGameOpen()) { await sleep(60e3); continue; }
    // every third game re-measures the best (the noise is big), the rest try a variant of it
    // candidates.json: variants to try before random ones (from how Tier 1s play in footage: ai/t1stats.py), merged onto the best
    let cand = null;
    try { const q = JSON.parse(fs.readFileSync(CAND, 'utf8')); if (q.length) { cand = { ...best.tune, ...q.shift() }; fs.writeFileSync(CAND, JSON.stringify(q)); } } catch {}
    const trial = pending ? pending.tune : cand && best.runs.length >= 2 && game % 3 !== 0 ? cand : best.runs.length < 2 || game % 3 === 0 ? best.tune : mutate(best.tune);
    if (cand && trial !== cand) try { const q = JSON.parse(fs.readFileSync(CAND, 'utf8')); q.unshift(cand); fs.writeFileSync(CAND, JSON.stringify(q)); } catch {}
    const isBest = trial === best.tune;
    const { lines, joined } = await play(trial);
    game++;
    const r = score(lines);
    log(`T${best.tier} ${isBest ? 'BEST ' : 'try  '} ${tuneStr(trial)} | score ${r.s.toFixed(3)} share ${(r.share * 100).toFixed(1)}% W${r.wins}-L${r.losses} hits ${r.hits}-${r.taken} acc ${(r.acc * 100).toFixed(0)}% crit ${(r.crit * 100).toFixed(0)}% reach ${r.reach.toFixed(2)} fights ${r.n}${joined ? '' : ' (world never loaded)'}`);
    coach(lines);
    if (r.n < 3) { await sleep(30e3); continue; }   // stopped early or broken: no verdict
    if (isBest) {
      best.runs = [...best.runs.slice(-4), r.s];
      // the ladder: winning the trade over two measurements of the best: a tier up; badly losing: a tier down
      const last2 = best.runs.slice(-2);
      if (false && last2.length === 2 && last2.every(x => x > 0.6) && best.tier < 9) { best.tier++; best.runs = []; log(`LADDER UP: now vs tier ${best.tier} (${best.tier === 9 ? 'HT1' : best.tier === 8 ? 'LT1' : 'HT2'})`); }
      else if (false && last2.length === 2 && last2.every(x => x < 0.3) && best.tier > 5) { best.tier--; best.runs = []; log(`ladder down: now vs tier ${best.tier}`); }
    }
    else if (pending && tuneStr(pending.tune) === tuneStr(trial)) {
      // the confirming re-run: both games together must still beat the best (one lucky game is noise: +-1.5%)
      const two = (pending.s + r.s) / 2;
      if (two > avg(best) + 0.01) {
        log(`NEW BEST (confirmed, ${two.toFixed(3)} over 2 > ${avg(best).toFixed(3)}): ${tuneStr(trial)}`);
        best = { tune: trial, runs: [pending.s, r.s], tier: best.tier };
        writeUserTune(trial);
      } else log(`not confirmed (${two.toFixed(3)} over 2)`);
      pending = null;
    } else if (r.s > avg(best) + 0.02) { pending = { tune: trial, s: r.s }; log('promising: re-running it to confirm'); }
    fs.writeFileSync(BEST, JSON.stringify(best, null, 1));
  }
  log('tuner done');
})();
