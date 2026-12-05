'use strict';
// Orbit AI: the PvP bot. You set up the practice: open a singleplayer world with something to fight
// (a PvP bot, a practice map), press F8 in game and the agent's pilot (Ai.java) takes over your
// player. While the trainer here runs, every fight teaches it; without the trainer it just plays.
// This module runs the trainer (ai/trainer.py, PyTorch), reports progress for the AI page and
// prepares videos fed to it. The pilot and trainer talk through files in <data>\ai.
const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const P = require('./paths');

const DIR = path.join(P.DATA, 'ai');
const VIDEOS = path.join(DIR, 'videos');
const TRAINER = path.join(__dirname, '..', 'ai', 'trainer.py');
const FRAME = { w: 128, h: 72, fps: 20 };   // what a video becomes: small grey frames, 20 a second like game ticks

/** A Python with PyTorch: the one set in settings, else the brain project's (AMD ROCm build). */
function python(custom) {
  const c = [custom, path.join(require('os').homedir(), 'Downloads', 'brain', '.venv', 'Scripts', 'python.exe')];
  return c.find(p => p && fs.existsSync(p)) || null;
}

/** JVM flags for every game Orbit starts: where the pilot finds its brain and writes its fights. */
const jvmArgs = () => [`-Dorbit.ai.dir=${DIR}`];

// ---------------------------------------------------------------- the trainer process
let trainer = null;
// A trainer started outside this Orbit (another window, a script) keeps status.json fresh: never run two.
const otherTrainer = () => { try { return !trainer && Date.now() - fs.statSync(path.join(DIR, 'status.json')).mtimeMs < 5000; } catch { return false; } };

function startTrainer(customPython, log) {
  if (trainer || otherTrainer()) return;
  const py = python(customPython);
  if (!py) throw new Error('Training needs Python with PyTorch. Set its python.exe in Tune > Launcher.');
  fs.mkdirSync(DIR, { recursive: true });
  const proc = spawn(py, [TRAINER, DIR], { cwd: path.dirname(TRAINER), windowsHide: true });
  trainer = proc;
  let buf = '';
  const lines = d => { buf += d; let i; while ((i = buf.indexOf('\n')) >= 0) { const l = buf.slice(0, i).trim(); buf = buf.slice(i + 1); if (l && !/offload-arch/.test(l)) log(l); } };
  proc.stdout.setEncoding('utf8').on('data', lines);
  proc.stderr.setEncoding('utf8').on('data', lines);
  proc.on('exit', code => { if (trainer === proc) trainer = null; log(`[trainer] exited (${code})`); });
}

/** Asks the trainer to stop after its current step (it checkpoints every update), then makes sure. */
function stopTrainer() {
  const proc = trainer;
  try { fs.writeFileSync(path.join(DIR, 'stop'), ''); } catch {}   // also stops a trainer this Orbit did not start
  if (!proc) return;
  setTimeout(() => { if (trainer === proc) proc.kill(); }, 8000);
}

// ---------------------------------------------------------------- videos
function ffmpeg() {
  return [path.join(require('os').homedir(), 'Downloads', 'clutch', 'bin', 'ffmpeg.exe')].find(p => fs.existsSync(p)) || null;
}
const extracting = new Set();
const YTDLP = path.join(P.DATA, 'tools', 'yt-dlp');   // yt-dlp + yt-dlp-ejs, hash-pinned from PyPI (no certifi: Windows certs)
const downloading = new Map();                        // link -> { name, pct }

/** Copies videos into the AI's folder and turns each into frames the video model will learn from. */
async function addVideos(files) {
  fs.mkdirSync(VIDEOS, { recursive: true });
  for (const src of files) {
    const dst = path.join(VIDEOS, path.basename(src));
    if (!fs.existsSync(dst)) await fs.promises.copyFile(src, dst);
    extract(dst);
  }
  return videos();
}

/** Downloads YouTube links (videos or playlists) with yt-dlp, small (360p, no audio), then reads their frames. */
function addLinks(text, customPython) {
  const links = [...new Set((String(text).match(/https?:\/\/\S+/g) || []).filter(u => /^https?:\/\/([\w-]+\.)?(youtube\.com|youtu\.be)\//i.test(u)))];
  if (!links.length) throw new Error('Paste a YouTube link (youtube.com or youtu.be).');
  const py = python(customPython);
  if (!py || !fs.existsSync(YTDLP)) throw new Error('YouTube links need yt-dlp in ' + YTDLP);
  fs.mkdirSync(VIDEOS, { recursive: true });
  for (const url of links) {
    if (downloading.has(url)) continue;
    const job = { name: url, pct: 0 };
    downloading.set(url, job);
    const proc = spawn(py, ['-m', 'yt_dlp', '--js-runtimes', 'node', '--no-playlist', '--restrict-filenames', '--no-overwrites',
      '-f', 'bv*[height<=360]/b[height<=360]/b', '-o', path.join(VIDEOS, '%(title).60B [%(id)s].%(ext)s'),
      '--print', 'before_dl:TITLE %(title)s', '--print', 'after_move:FILE %(filepath)s',
      '--progress', '--newline', '--progress-template', 'download:PCT %(progress._percent)d', url],
      { windowsHide: true, env: { ...process.env, PYTHONPATH: YTDLP } });
    let buf = '', err = '';
    proc.stdout.setEncoding('utf8').on('data', d => {
      buf += d; let i;
      while ((i = buf.indexOf('\n')) >= 0) {
        const l = buf.slice(0, i).trim(); buf = buf.slice(i + 1);
        if (l.startsWith('TITLE ')) Object.assign(job, { name: l.slice(6), pct: 0 });
        else if (l.startsWith('PCT ')) job.pct = +l.slice(4) || 0;
        else if (l.startsWith('FILE ')) extract(l.slice(5));
      }
    });
    proc.stderr.setEncoding('utf8').on('data', d => { err = (err + d).slice(-400); });
    proc.on('exit', code => { downloading.delete(url); if (code) console.log('[ai] yt-dlp failed for', url, err.trim()); });
  }
  return videos();
}

function extract(video) {
  const out = video + '.frames', meta = video + '.json', ff = ffmpeg();
  if (!ff || extracting.has(video) || fs.existsSync(meta)) return;
  extracting.add(video);
  const proc = spawn(ff, ['-v', 'error', '-y', '-i', video, '-vf', `fps=${FRAME.fps},scale=${FRAME.w}:${FRAME.h},format=gray`, '-f', 'rawvideo', out], { windowsHide: true });
  proc.on('exit', code => {
    extracting.delete(video);
    if (code === 0 && fs.existsSync(out)) {
      const frames = Math.floor(fs.statSync(out).size / (FRAME.w * FRAME.h));
      fs.writeFileSync(meta, JSON.stringify({ ...FRAME, frames }));
    }
  });
}

function videos() {
  let names = [];
  try { names = fs.readdirSync(VIDEOS).filter(n => /\.(mp4|mkv|mov|webm|avi)$/i.test(n)); } catch {}
  const list = names.map(n => {
    const v = path.join(VIDEOS, n);
    let meta = null;
    try { meta = JSON.parse(fs.readFileSync(v + '.json', 'utf8')); } catch {}
    return { name: n, ready: !!meta, watched: fs.existsSync(v + '.labels.npz'), working: extracting.has(v), minutes: meta ? +(meta.frames / FRAME.fps / 60).toFixed(1) : 0 };
  });
  for (const j of downloading.values()) list.push({ name: j.name, ready: false, working: true, minutes: 0, progress: `Downloading ${j.pct}%` });
  return list;
}

// ---------------------------------------------------------------- status for the AI page
function status(customPython) {
  let s = {};
  try { s = JSON.parse(fs.readFileSync(path.join(DIR, 'status.json'), 'utf8')); } catch {}
  const vids = videos();
  return {
    version: 0, steps: 0, target: 2000000, fights: 0, wins: 0, losses: 0, winRate: 0, accuracy: 0, onTarget: 0,
    avgDealt: 0, avgTaken: 0, understanding: 0, ...s,
    trainerRunning: !!trainer || otherTrainer(), python: !!python(customPython), ffmpeg: !!ffmpeg(), youtube: fs.existsSync(YTDLP),
    videos: vids, videoMinutes: +vids.reduce((a, v) => a + v.minutes, 0).toFixed(1),
  };
}

module.exports = { DIR, jvmArgs, startTrainer, stopTrainer, addVideos, addLinks, videos, status, python };
