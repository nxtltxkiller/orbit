'use strict';
const os = require('os');
const path = require('path');

const WIN = process.platform === 'win32';
const HOME = os.homedir();
const APPDATA = process.env.APPDATA || HOME;
// Orbit's data (instance, mods, settings, logs) lives in the user folder, outside AppData. Programs
// started by a packaged (MSIX) app, such as the Claude app's tools, have new folders they create
// under AppData\Roaming and AppData\Local redirected into that app's private copy; on 2026-09-27
// that split Orbit into two diverging views (the game Orbit launched lacked mods installed from
// inside). The user folder itself is never redirected, so every process sees the same files.
const DATA = path.join(HOME, '.orbit');

module.exports = {
  // Windows keeps .minecraft in AppData\Roaming; Linux (Submergeble OS) in the home folder.
  MC: WIN ? path.join(APPDATA, '.minecraft') : path.join(HOME, '.minecraft'),
  LUNAR_MODS: path.join(HOME, '.lunarclient', 'profiles', '1.21', 'mods', 'fabric-1.21.11'),
  DATA,
  // Earlier homes of the same data, newest first; the first with settings is migrated once (migrate.js).
  LEGACY_DATA: WIN ? [path.join(process.env.LOCALAPPDATA, 'Orbit'), path.join(APPDATA, 'Orbit')] : [],
  INSTANCE: path.join(DATA, 'instance'),
  NATIVES: path.join(DATA, 'natives'),
  // Java NIO's loopback pipe breaks when the temp path has a space in it (a user name like "First Last").
  NIO_TMP: WIN ? 'C:\\ProgramData\\Orbit' : path.join(os.tmpdir(), 'orbit'),
  AGENT: process.env.ORBIT_AGENT_JAR || path.join(__dirname, '..', 'agent', 'stutter-agent.jar'),   // ORBIT_AGENT_JAR: the AI tuner's snapshot (so a rebuild never hits a locked jar)
  MC_VERSION: '1.21.11',   // main.js sets it from settings.gameVersion (the modpack's Minecraft version)
  LOADER_VERSION: '',       // pinned Fabric loader ('' = newest installed; 'auto' keeps that the newest stable)
};
