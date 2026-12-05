'use strict';
// One-time move of Orbit's data into %USERPROFILE%\.orbit from an older home (see paths.js).
// Copies everything except the shared-folder junctions (saves, screenshots... are links into
// .minecraft and are re-created) and Chromium's lock files. The old folder is left as a backup.
const fs = require('fs');
const path = require('path');
const P = require('./paths');

function copyTree(src, dst) {
  fs.mkdirSync(dst, { recursive: true });
  for (const e of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, e.name), d = path.join(dst, e.name);
    let st;
    try { st = fs.lstatSync(s); } catch { continue; }
    if (st.isSymbolicLink()) continue;                        // junctions are re-linked, not copied
    if (/^(lockfile|Singleton\w*)$/i.test(e.name)) continue;  // Chromium locks from a running Orbit
    if (st.isDirectory()) copyTree(s, d);
    else if (!fs.existsSync(d)) {
      try { fs.copyFileSync(s, d); } catch { /* locked by a running Orbit/game: caches, safe to skip */ }
    }
  }
}

/** Moves the data over if this is the first start with the new location. True if it did. */
function migrateData() {
  if (fs.existsSync(path.join(P.DATA, 'settings.json'))) return false;
  const from = P.LEGACY_DATA.find(d => fs.existsSync(path.join(d, 'settings.json')));
  if (!from) return false;
  copyTree(from, P.DATA);
  return true;
}

module.exports = { migrateData, copyTree };
