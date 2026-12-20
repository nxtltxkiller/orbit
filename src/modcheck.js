'use strict';
// Keeps the game startable whatever loader or Minecraft version the modpack is set to: Fabric refuses to start when
// any mod's "depends" (fabricloader / minecraft) isn't met, it never just skips the mod. Before each Play, mods
// that can't run are moved to ~/.orbit/mods-held/<mc>/ and come back by themselves once the loader or version fits.
// Unknown range syntax counts as compatible: a mod is only held when we are sure it can't load.
const fs = require('fs');
const path = require('path');
const { readEntry } = require('./modinfo');
const { cmpVer } = require('./game');

const clean = v => String(v).trim().replace(/-$/, '');
const parts = v => clean(v).split(/[.+-]/);

/** One Fabric/semver predicate: ">=0.19.2", "~1.21.11", "^0.19", "1.21.x", "*", "1.21.11". */
function pred(ver, p) {
  p = p.trim();
  if (!p || p === '*' || p === 'x') return true;
  const m = p.match(/^(>=|<=|>|<|=|~|\^)?\s*(.+)$/);
  if (!m) return true;
  const op = m[1] || '=', want = clean(m[2]);
  if (/(^|\.)[x*X](\.|$)/.test(want)) {   // wildcard: the parts before it must match
    const w = parts(want), v = parts(ver);
    for (let i = 0; i < w.length && !/^[x*X]$/.test(w[i]); i++) if ((parseInt(w[i], 10) || 0) !== (parseInt(v[i], 10) || 0)) return false;
    return true;
  }
  const c = cmpVer(ver, want);
  switch (op) {
    case '>=': return c >= 0;
    case '<=': return c <= 0;
    case '>': return c > 0;
    case '<': return c < 0;
    case '~': return c >= 0 && parts(ver).slice(0, 2).join('.') === parts(want).slice(0, 2).join('.');
    case '^': { const w = parts(want), v = parts(ver), k = w[0] === '0' ? 2 : 1; return c >= 0 && v.slice(0, k).join('.') === w.slice(0, k).join('.'); }
    default: return c === 0;
  }
}
/** A depends value: a string (space = AND, "||" = OR) or an array of strings (any one). */
function satisfies(ver, spec) {
  if (spec == null) return true;
  if (Array.isArray(spec)) return !spec.length || spec.some(s => satisfies(ver, s));
  if (typeof spec !== 'string') return true;
  return spec.split('||').some(alt => alt.trim().split(/\s+/).every(p => pred(ver, p)));
}

/** Why this jar can't run with this loader / Minecraft, or '' when it can (or we can't tell). */
function problem(file, loader, mc) {
  let d;
  try { d = JSON.parse(readEntry(file, 'fabric.mod.json').toString('utf8')).depends || {}; } catch { return ''; }
  if (loader && !satisfies(loader, d.fabricloader)) return `needs Fabric loader ${[].concat(d.fabricloader).join(' or ')}`;
  if (mc && !satisfies(mc, d.minecraft)) return `needs Minecraft ${[].concat(d.minecraft).join(' or ')}`;
  return '';
}

/** Moves mods that can't run out of modsDir, and back the ones that now can. Returns { held: [{file, why}], back: [] }. */
function sync(modsDir, heldDir, loader, mc) {
  const held = [], back = [];
  const jars = dir => { try { return fs.readdirSync(dir).filter(n => /\.jar(\.disabled)?$/i.test(n)); } catch { return []; } };
  for (const n of jars(heldDir)) {
    if (!problem(path.join(heldDir, n), loader, mc) && !fs.existsSync(path.join(modsDir, n))) { fs.renameSync(path.join(heldDir, n), path.join(modsDir, n)); back.push(n); }
  }
  for (const n of jars(modsDir)) {
    if (/\.disabled$/i.test(n)) continue;   // switched off already: Fabric ignores it
    const why = problem(path.join(modsDir, n), loader, mc);
    if (!why) continue;
    fs.mkdirSync(heldDir, { recursive: true });
    fs.renameSync(path.join(modsDir, n), path.join(heldDir, n));
    held.push({ file: n, why });
  }
  // Mods that need a mod we just held can't start either: hold them too (only ids we held, so jar-in-jar
  // modules of fabric-api etc. never count as missing).
  const info = f => { try { return JSON.parse(readEntry(f, 'fabric.mod.json').toString('utf8')); } catch { return null; } };
  const gone = new Set();
  for (const h of held) { const j = info(path.join(heldDir, h.file)); if (j) [j.id, ...(j.provides || [])].forEach(i => gone.add(i)); }
  // another copy that does fit is still there: nothing is missing
  for (const n of jars(modsDir)) { if (/\.disabled$/i.test(n)) continue; const j = info(path.join(modsDir, n)); if (j) [j.id, ...(j.provides || [])].forEach(i => gone.delete(i)); }
  for (let more = gone.size > 0; more;) {
    more = false;
    for (const n of jars(modsDir)) {
      if (/\.disabled$/i.test(n)) continue;
      const j = info(path.join(modsDir, n)), need = j && Object.keys(j.depends || {}).find(k => gone.has(k));
      if (!need) continue;
      fs.renameSync(path.join(modsDir, n), path.join(heldDir, n));
      held.push({ file: n, why: `needs ${need}, which was held` });
      [j.id, ...(j.provides || [])].forEach(i => gone.add(i));
      more = true;
    }
  }
  return { held, back: back.filter(n => !held.some(h => h.file === n)) };
}

module.exports = { satisfies, problem, sync };

if (require.main === module) {   // self-check: node src/modcheck.js
  const a = require('assert');
  a(satisfies('0.19.3', '>=0.19.2') && !satisfies('0.19.1', '>=0.19.2'));
  a(satisfies('0.19.3', '>=0.18.0') && satisfies('0.19.3', ['>=0.17.0']) && satisfies('0.19.3', '*'));
  a(satisfies('1.21.11', '~1.21.11') && !satisfies('1.21.10', '~1.21.11') && !satisfies('26.3', '~1.21.11'));
  a(satisfies('1.21.11', '>=1.21.6 <=1.21.11') && !satisfies('1.21.5', '>=1.21.6 <=1.21.11'));
  a(satisfies('1.21.11', '1.21.x') && !satisfies('26.3', '1.21.x') && satisfies('1.21.11', '1.21.11') && !satisfies('1.21.10', '1.21.11'));
  a(satisfies('1.21.11', ['1.21.10', '1.21.11']) && satisfies('1.21.11', '>=1.21.11-') && satisfies('0.20.1', '^0.20.0') && !satisfies('0.21.0', '^0.20.0'));
  console.log('modcheck ok');
}
