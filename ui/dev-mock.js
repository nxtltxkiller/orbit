'use strict';
// Browser-only preview of the UI (no Electron): stands in for the preload bridge.
// Inside Orbit the real bridge already exists, so this does nothing; package.ps1 also leaves it out.
if (!window.orbit) {
  const wait = (v, ms = 120) => new Promise(r => setTimeout(() => r(v), ms));
  const mods = ['Sodium', 'Lithium', 'FerriteCore', 'Entity Culling', 'ImmediatelyFast', 'Zoomify', 'Freelook', 'AppleSkin', 'Fabric API', 'Mod Menu', 'Simple Voice Chat', 'Quick Flick', 'ClientSideCrystals', 'VulkanMod']
    .map((name, i) => ({ id: name.toLowerCase().replace(/\s+/g, '-'), name, version: `1.${i}.0`, description: '', enabled: name !== 'VulkanMod', blocked: name === 'VulkanMod', file: name + '.jar' }));
  const settings = { renderer: 'vulkan', ramMb: 4096, highPriority: true, gc: 'zgc', fpsPreset: 'auto', autoAnswers: { renderDistance: 6, simulationDistance: 5, play: 'pvp', priority: 'fps' }, offlineName: new URLSearchParams(location.search).get('name') || 'NTx', stutterMeter: true, hideWhilePlaying: true,
    history: [{ at: Date.now() - 3.6e6, renderer: 'vulkan', playMin: 12.4, freezes: 3, perMin: 0.2, worstMs: 31, hitches: 2, hitchesPerMin: 0.2, overwolf: false },
      { at: Date.now() - 8.6e7, renderer: 'opengl', playMin: 20.1, freezes: 8, perMin: 0.4, worstMs: 44, hitches: 5, hitchesPerMin: 0.3, overwolf: false }] };
  const hits = ['Sodium', 'Iris Shaders', 'Fresh Animations', 'Zoomify', 'Entity Culling', 'Mod Menu'].map((t, i) => ({ id: 'p' + i, title: t, author: 'someone', description: 'A very good mod that does a thing for your game and makes it faster.', downloads: 1e6 * (6 - i), icon: null, categories: ['optimization', 'fabric'], type: 'mod' }));
  const base = { color: 'ffffff', bg: '6f000000', shadow: true, scale: 1 };
  const hudLayout = { enabled: true, modules: {
    keystrokes: { ...base, on: true, anchor: 'topRight', x: -6.5, y: 20.88, scale: 1.26, bg: '66000000', pressedBg: 'ccffffff', pressedColor: '000000', mouse: true, space: true, cps: true },
    cps: { ...base, on: true, anchor: 'topRight', x: -4, y: 4, scale: 1.17, right: true }, fps: { ...base, on: true, anchor: 'topLeft', x: 4, y: 4 },
    ping: { ...base, on: true, anchor: 'topLeft', x: 4, y: 22 }, coords: { ...base, on: false, anchor: 'topLeft', x: 4, y: 40, facing: true },
    armor: { ...base, on: true, anchor: 'bottomRight', x: -4, y: -4, bg: '00000000', durability: 'right', hand: true },
    totems: { ...base, on: true, anchor: 'bottomCenterRight', x: 4, y: -3, bg: '00000000', showZero: true },
    day: { ...base, on: true, anchor: 'topLeft', x: 0, y: 89.6, scale: 1.12 }, speed: { ...base, on: true, anchor: 'bottomCenterLeft', x: -4, y: -3 },
    clock: { ...base, on: false, anchor: 'topCenter', x: 0, y: 4, h24: true },
    effects: { ...base, on: true, anchor: 'middleLeft', x: 4, y: 0 } } };
  const skins = [{ id: 'frost-knight', name: 'Frost Knight', slim: false, builtin: true, source: 'orbit', added: 0, data: 'dev-tex/frost-knight.png' },
    { id: 'u-steve', name: "NTxSWEATWASDTAP's skin", slim: false, builtin: false, source: 'account', added: 1, data: 'steve.png' }];
  window.orbit = {
    aiStatus: () => wait({ phase: 'training', version: 37, steps: 75776, target: 2000000, fights: 214, wins: 61, losses: 120, timeouts: 33, winRate: 0.34, accuracy: 0.41, onTarget: 0.52, critRate: 0.63, exam: {"theory":{"forward/back":{"score":1,"guessing":0.776},"strafe":{"score":1,"guessing":0.493},"jump":{"score":0.85,"guessing":0.849},"sprint":{"score":1,"guessing":0.516},"overall":0.963,"moves":134932},"practical":{"rounds":20,"wins":14,"trade":1,"hitsPerRound":5.9,"crits":0.027,"smashes":1,"stunSlams":0.254,"pearlCatches":null,"lunges":0.208,"webs":null},"started":1790567350408}, avgReach: 2.87, video: { readerVersion: 4, readerAccuracy: 0.74, practiceMinutes: 38.5, watchedMinutes: 21.3, examples: 18000 }, avgDealt: 9.4, avgHits: 6.2, avgHitsTaken: 4.8, avgTaken: 12.1, understanding: 40.3, uptimeSec: 3920, trainerRunning: true, python: true, ffmpeg: true,
      videos: [{ name: 'stray pvp montage.mp4', ready: true, watched: true, working: false, minutes: 6.2 }, { name: 'ranked duels.mkv', ready: false, working: true, minutes: 0 }], videoMinutes: 6.2 }),
    aiStart: () => wait({ started: true }), aiStop: () => wait(null), aiAddVideos: () => wait([]), aiAddLinks: () => wait([]),
    capeList: () => wait({ worn: '', capes: [{"id":"orbit","name":"Orbit","rare":false,"unlocked":true,"data":"dev-tex/capes/orbit.png"},{"id":"frost","name":"Frost","rare":false,"unlocked":true,"data":"dev-tex/capes/frost.png"},{"id":"ember","name":"Ember","rare":false,"unlocked":true,"data":"dev-tex/capes/ember.png"},{"id":"void","name":"Void","rare":false,"unlocked":true,"data":"dev-tex/capes/void.png"},{"id":"founder","name":"Founder","rare":true,"unlocked":true,"data":"dev-tex/capes/founder.png"},{"id":"glacier","name":"Glacier Crown","rare":true,"unlocked":false,"data":"dev-tex/capes/glacier.png"},{"id":"aurora","name":"Aurora","rare":true,"unlocked":false,"data":"dev-tex/capes/aurora.png"},{"id":"lightning","name":"Lightning","rare":true,"unlocked":true,"frames":8,"data":"dev-tex/capes/lightning.png","frameUrls":["dev-tex/capes/lightning_0.png","dev-tex/capes/lightning_1.png","dev-tex/capes/lightning_2.png","dev-tex/capes/lightning_3.png","dev-tex/capes/lightning_4.png","dev-tex/capes/lightning_5.png","dev-tex/capes/lightning_6.png","dev-tex/capes/lightning_7.png"]},{"id":"trapper","name":"Trapper","rare":true,"unlocked":true,"data":"dev-tex/capes/trapper.png"},{"id":"cyber","name":"Cyber","rare":true,"unlocked":true,"frames":8,"data":"dev-tex/capes/cyber.png","frameUrls":["dev-tex/capes/cyber_0.png","dev-tex/capes/cyber_1.png","dev-tex/capes/cyber_2.png","dev-tex/capes/cyber_3.png","dev-tex/capes/cyber_4.png","dev-tex/capes/cyber_5.png","dev-tex/capes/cyber_6.png","dev-tex/capes/cyber_7.png"]}], pet: { unlocked: true, on: true, variant: "storm", worn: "", variants: ["snow","storm","trapper","midnight","skin"].map(id => (id === "skin" ? { id, name: "My skin", fromSkin: true, data: null } : { id, name: id[0].toUpperCase() + id.slice(1), data: "dev-tex/pets/bunny_" + id + ".png" })) } }),
    ranked: { state: () => wait({ kits: [{ kit: 'Sword', sr: 1950, tier: 'HT1', w: 30, l: 1 }, { kit: 'Crystal', sr: 1720, tier: 'HT2', w: 12, l: 1 }, { kit: 'UHC', sr: 1480, tier: 'LT3', w: 4, l: 2 }], sr: 1368, tier: 'HT4', wins: 23, losses: 11, offline: false, tiers: ['LT5','HT5','LT4','HT4','LT3','HT3','LT2','HT2','LT1','HT1'],
      board: [['Swight',1750,'HT2'],['KhalihMatralys',1540,'HT3'],['Theobald',1405,'LT3'],['NTxSWEATWASDTAP',1368,'HT4'],['trapperboy',1210,'LT4'],['Dumpling',1180,'HT5'],['zxq',1020,'LT5']].map(([name, sr, tier], i) => ({ name, sr, tier, uuid: name.toLowerCase(), at: Date.now() / 1000 - (i === 0 ? 60 : 3600 * i) })),
      matches: [{ t: Date.now() - 300000, opp: 'Swight', res: 'L', delta: -9, oppSr: 1750, src: 'PvPHQ', counted: true, why: '', server: 'pvplegacy.net' },
        { t: Date.now() - 900000, opp: 'Theobald', res: 'W', delta: 27, oppSr: 1405, src: 'Orbit', counted: true, why: '', server: 'minemen.club' },
        { t: Date.now() - 1500000, opp: 'trapperboy', res: 'W', delta: 0, oppSr: 1210, src: 'Orbit', counted: false, why: '6 matches vs trapperboy today', server: 'example.ply.gg' },
        { t: Date.now() - 7200000, opp: 'Dumpling', res: 'W', delta: 14, oppSr: 1150, src: 'PvPTiers', counted: true, why: '', server: 'eu.pvplegacy.net' }] }) },
    coach: { open: () => wait(null), report: () => wait({ samples: { fights: 40, seconds: 852, hits: 541, taken: 633 }, focus: ['jr', 'strafe', 'trade'], strengths: ['crits', 'accuracy', 'sprint'], wins: 14, losses: 19, recent: [],
      skills: [['aim','Aim tracking',56.6,'%',55,0,1.03],['timing','Hit timing',67.1,'%',80,0,0.84],['accuracy','Click accuracy',66.5,'%',45,0,1.25],['crits','Crits',53.2,'%',35,0,1.25],['sprint','Sprint hits (W-tap)',32.3,'%',30,0,1.08],['jr','Jump resets',26.5,'%',50,0,0.53],['strafe','Strafing',24,'%',40,0,0.6],['spacing','Spacing',2.37,' blocks',2.7,2,0.88],['trade','Trading',0.85,'x',1.2,2,0.71]]
        .map(([id, name, value, unit, target, decimals, score]) => ({ id, name, value, unit, target, decimals, score, what: 'Times you jumped within one tick of getting hit on the ground.', tip: 'Jump the instant you get hit: it cancels much of the knockback, so you stay in range to hit back. Watch for the red hurt flash and press space with it.', videos: [{ title: 'Jump reset tutorial', url: '#' }, { title: 'How to reduce knockback', url: '#' }] })) }) },
    winter: (() => {
      const names = { 'pack-xmas-snowflake': 'Snowflake', 'pack-xmas-candycane': 'Candy Cane', 'pack-xmas-ornament': 'Ornament', 'pack-xmas-wreath': 'Wreath', 'pack-xmas-gingerbread': 'Gingerbread', 'pack-xmas-village': 'Snowy Village', 'pack-xmas-sleigh': 'Sleigh Ride', 'pack-xmas-tree': 'Christmas Tree', 'pack-xmas-northstar': 'Christmas Star', 'pack-xmas-newyear': 'New Year' };
      const cal = [['pack-xmas-snowflake', 1, 300], ['pack-xmas-candycane', 3, 400], ['pack-xmas-ornament', 5, 500], ['pack-xmas-wreath', 7, 600], ['pack-xmas-gingerbread', 10, 700], ['pack-xmas-village', 13, 800], ['pack-xmas-sleigh', 16, 900], ['pack-xmas-tree', 19, 1000], ['pack-xmas-northstar', 0, 0], ['pack-xmas-newyear', 27, 0]];
      const st = { points: 850, days: 3, bought: new Set() };
      const make = () => ({ points: st.points, days: st.days, seasonDays: 27, dayMinutes: 15, todayMinutes: 10, todayCounted: false, inSeason: true, next: 'pack-xmas-ornament',
        rewards: cal.map(([id, need, price]) => { const earned = id !== 'pack-xmas-northstar' && st.days >= need; return { id, need, price, name: names[id], earned, bought: st.bought.has(id), owned: earned || st.bought.has(id), special: id === 'pack-xmas-northstar', data: 'dev-tex/wt/' + id + '.png', frameUrls: null }; }) });
      return { state: () => wait(make()), buy: id => { const r = cal.find(c => c[0] === id); st.points -= r[2]; st.bought.add(id); return wait(make()); } };
    })(),
    support: { state: () => wait({ owner: true, mine: [], inbox: [
        { id: 'a', name: 'trapperboy', kind: 'idea', text: 'can u add a mace kit tier and more trapper capes pls', at: Date.now() - 3600000, replies: [] },
        { id: 'b', name: 'Theobald', kind: 'question', text: 'how do i get the dragon aura?', at: Date.now() - 7200000, replies: [{ text: 'Right Shift > Wardrobe > Auras > Dragons', at: Date.now() - 7000000, me: true }] }] }),
      send: () => wait(null), reply: () => wait(null) },
    mem: () => wait({ free: 7.4 * 1073741824, total: 15.9 * 1073741824 }),
    rankedMe: () => wait({ name: 'NTxSWEATWASDTAP', uuid: '26b326bc581b45d4b90f8f3dce9f5295' }),
    friends: (() => { let l = [{ name: 'Swight', uuid: 'swight' }, { name: 'inwardo', uuid: 'inwardo' }]; return {
      list: () => wait(l), add: n => wait(l = [...l, { name: n, uuid: n.toLowerCase() }]), remove: u => wait(l = l.filter(f => f.uuid !== u)) }; })(),
    games: {
      list: () => wait({ launchers: { steam: true, epic: true, riot: false }, games: [
        ['minecraft', 'Minecraft', 1, 'Orbit'], ['roblox', 'Roblox', 1, 'Microsoft Store'], ['cs2', 'Counter-Strike 2', 1, 'Steam', 730], ['valorant', 'VALORANT', 0, 'Riot'],
        ['fortnite', 'Fortnite', 0, 'Epic'], ['lol', 'League of Legends', 0, 'Riot'], ['rocketleague', 'Rocket League', 1, 'Epic'], ['marvel', 'Marvel Rivals', 0, 'Steam', 2767030],
        ['apex', 'Apex Legends', 0, 'Steam', 1172470], ['ow2', 'Overwatch 2', 0, 'Steam', 2357570], ['thefinals', 'THE FINALS', 0, 'Steam', 2073850], ['dota2', 'Dota 2', 0, 'Steam', 570],
        ['genshin', 'Genshin Impact', 0, 'Epic'], ['gtav', 'GTA V Enhanced', 0, 'Steam', 3240220],
      ].map(([id, name, inst, via, steam]) => ({ id, name, installed: !!inst, via, tag: id === 'gtav' ? 'Paid' : 'Free', cover: steam ? `https://cdn.cloudflare.steamstatic.com/steam/apps/${steam}/library_600x900.jpg` : '' })) }, 300),
      launch: id => wait(id === 'valorant' ? 'installer' : 'launching', 900),
      meta: id => wait({ dev: 'Valve', genres: ['Action', 'Free To Play'], released: '21 Aug, 2012', price: 'Free to play',
        hero: 'https://cdn.cloudflare.steamstatic.com/steam/apps/730/library_hero.jpg', short: 'For over two decades, Counter-Strike has offered an elite competitive experience, one shaped by millions of players from across the globe.',
        desc: 'Counter-Strike 2 is the largest technical leap forward in Counter-Strike history, ensuring new features and updates for years to come.\n\nAll-new visual effects, upgraded maps and responsive smokes.',
        shots: [1, 2, 3].map(() => 'https://cdn.cloudflare.steamstatic.com/steam/apps/730/library_hero.jpg') }, 400),
    },
    rebounce: {
      status: () => wait({ online: true, ping: 24, cpu: 17, ramUsed: 9.4e9, ramTotal: 16.2e9, os: { build: 26300, name: 'Windows 11', supported: true }, warp: { installed: false }, autoPriority: true, dnsRestore: false }, 300),
      latency: t => wait(t.map((x, i) => ({ ...x, ip: '1.1.1.1', samples: [22, 24, 23, 31, 22, i === 3 ? null : 24, 23, 25], min: 22 + i * 9, avg: 24 + i * 11, jitter: 2.8 + i, loss: i === 3 ? 13 : 0 })), 900),
      dns: () => wait({ current: { adapter: 'Ethernet', servers: ['192.168.29.1'] }, rows: [{ name: 'Your current DNS', servers: ['192.168.29.1'], ms: 20, current: true }, { name: 'Cloudflare', servers: ['1.1.1.1', '1.0.0.1'], ms: 25 }, { name: 'Quad9', servers: ['9.9.9.9', '149.112.112.112'], ms: 28 }, { name: 'Google', servers: ['8.8.8.8', '8.8.4.4'], ms: 50 }, { name: 'AdGuard (blocks ads)', servers: ['94.140.14.14', '94.140.15.15'], ms: 63 }, { name: 'OpenDNS', servers: ['208.67.222.222', '208.67.220.220'], ms: 87 }] }, 1200),
      dnsSet: () => wait({}, 800), dnsFlush: () => wait(true), ip: () => wait({ ip: '49.43.225.112', country: 'IN', warp: false }, 400),
      warp: on => wait({ warp: { installed: true, connected: on }, ip: { ip: on ? '104.28.1.7' : '49.43.225.112' } }, 1200), renew: () => wait({ ip: '49.43.225.112' }, 1500),
      games: () => wait({ installed: [{ store: 'Steam', name: 'Counter-Strike 2', launch: 'steam://rungameid/730' }, { store: 'Epic', name: 'Rocket League', launch: 'x' }, { store: 'Roblox', name: 'Roblox', launch: '' }], running: ['javaw.exe'], autoPriority: true }, 500),
      priority: on => wait(on), launch: () => wait(), openWarp: () => wait(),
    },
    nitro: { list: () => wait([
        { id: 'g1', group: 'gaming', title: 'Game Mode on', why: 'Windows gives the game priority.', gain: 'small', rec: 'do', admin: false, applied: true },
        { id: 'g2', group: 'gaming', title: 'Hardware GPU scheduling', why: 'Lower input lag on most GPUs.', gain: 'real', rec: 'do', admin: true, applied: false },
        { id: 'n1', group: 'network', title: 'Network throttling off', why: 'Stops Windows slowing network while games play.', gain: 'small', rec: 'do', admin: true, applied: false },
        { id: 's1', group: 'startup', title: 'Stop Teams starting with Windows', why: 'Frees RAM and CPU at boot.', gain: 'clean', rec: 'do', admin: false, applied: false }], 400),
      run: (a, ids) => wait({ ok: true, errors: [], log: ids.map(i => `${a} ${i}: done`) }, 600), network: () => wait(['== Before ==', '1.1.1.1 avg 16 ms', 'DNS -> 1.1.1.1 + 9.9.9.9', '== After ==', '1.1.1.1 avg 14 ms'], 800) },
    update: { now: () => wait('Orbit 1.1.4 is the newest.', 500), setKey: k => wait(!!k), hasKey: () => wait(false) },
    admin: (() => {
      let staff = [{ name: 'inwardo', role: 'CEO' }];
      return { who: () => wait(location.search.includes('viewer') ? { owner: false, viewer: true } : { owner: true, viewer: false }), staff: () => wait(staff), setStaff: l => wait(staff = l, 300), downloads: () => wait({ installs: 37, updates: 214, rows: [] }),
        players: () => wait([{ name: 'NTxSWEATWASDTAP', sr: 2131, tier: 'HT1' }, { name: 'inwardo', sr: 1420, tier: 'HT4' }]),
        demo: () => wait(Array.from({ length: 1000 }, (_, i) => ({ demo: true, name: 'DemoPlayer' + i, sr: 900 + (i * 37) % 1200, tier: 'LT3' }))) };
    })(),
    petSet: (on, variant) => wait({ pet: { unlocked: true, on, variant, worn: "", variants: ["snow","storm","trapper","midnight","skin"].map(id => (id === "skin" ? { id, name: "My skin", fromSkin: true, data: null } : { id, name: id[0].toUpperCase() + id.slice(1), data: "dev-tex/pets/bunny_" + id + ".png" })) } }),
    ownerStatus: () => wait({ owner: true, grants: [{ name: 'NTxSWEATWASDTAP', uuid: '26b3', cape: 'aurora', code: 'ORBIT-Bkmt8syAvyvT9HeVAu63mPtAWyYRUwkfxys3ONG9KGgXvJZgpKS_9mRCHCiLjoTaB3Fc1cQWX00B74xlvJPppgk', at: 1 }, { name: 'NTxSWEATWASDTAP', uuid: '26b3', cape: 'founder', code: 'ORBIT-BEazBP9Lh-SzYhkgX_FsFyHr_qBGA_YrE3kg6L03kkHyLMMftcE6HZA7De8aaTE5nEzFcJUhI7WMcCsumESAFwc', at: 1 }] }),
    ownerGrant: (who, cape) => wait({ code: 'ORBIT-TEST' + who, grants: [{ name: who, uuid: 'x', cape, code: 'ORBIT-TEST' + who, at: 2 }] }, 400),
    ownerUnlockMine: () => wait({ worn: '', capes: [], grants: [] }),
    capeRedeem: () => Promise.reject(new Error('That code was made for a different account.')),
    skinList: () => wait(skins.map(e => ({ ...e }))),
    skinAccount: () => wait({ profile: { name: 'NTxSWEATWASDTAP', skinUrl: 'x', slim: false }, currentId: 'u-steve', account: null,
      capes: [{ id: 'c1', alias: 'Migrator', data: 'dev-tex/cape.png', active: true }, { id: 'c2', alias: 'Vanilla', data: 'dev-tex/cape.png', active: false }] }, 600),
    skinAdd: x => { const e = { id: 'u-' + Date.now(), name: x.name, slim: x.slim, builtin: false, source: 'file', added: Date.now(), data: x.data }; skins.push(e); return wait({ entry: e, duplicate: false }); },
    skinUpdate: (id, p) => wait(Object.assign(skins.find(e => e.id === id), p)),
    skinRemove: id => { skins.splice(skins.findIndex(e => e.id === id), 1); return wait(skins); },
    skinFromName: n => { const e = { id: 'u-p' + n, name: n, slim: false, builtin: false, source: 'player', added: Date.now(), data: 'steve.png' }; skins.push(e); return wait({ entry: e, duplicate: false }, 500); },
    skinApply: (id, capeId) => wait({ orbitCape: capeId || '',  account: { name: 'NTxSWEATWASDTAP', uuid: '0', skinUrl: 'steve.png', slim: false }, profile: { name: 'NTxSWEATWASDTAP', skinUrl: id, slim: false, capes: [{ id: 'c1', active: true }] } }, 900),
    skinCape: id => wait({ account: { name: 'NTxSWEATWASDTAP', uuid: '0', skinUrl: 'steve.png', slim: false }, capes: [{ id: 'c1', active: id === 'c1' }, { id: 'c2', active: id === 'c2' }] }, 400),

    playtime: () => { const d = {}, k = t => { const x = new Date(t); return `${x.getFullYear()}-${String(x.getMonth() + 1).padStart(2, '0')}-${String(x.getDate()).padStart(2, '0')}`; };
      [95, 40, 0, 130, 62, 18, 75].forEach((m, i) => { if (m) d[k(Date.now() - (6 - i) * 864e5)] = m; });
      return wait({ totalMin: 2875, sessions: 61, longestMin: 212, firstAt: Date.now() - 70 * 864e5, days: d, today: k(Date.now()) }); },
    init: () => wait({ settings, account: { name: 'NTxSWEATWASDTAP', uuid: '0', skinUrl: 'steve.png', slim: false }, imported: true, lunarRunning: true, running: false, stats: null, log: ['[Orbit] preview'], baseline: { perMin: 72, note: 'Lunar + Overwolf, 25-26 Sep' }, javaPath: 'C:\\Program Files\\Eclipse Adoptium\\jdk-21\\bin\\javaw.exe', version: 'fabric-loader-0.19.3-1.21.11', totalRamMb: 15462 }),
    set: p => wait(Object.assign(settings, p)),
    versionInfo: () => wait({ game: settings.gameVersion || '1.21.11', loader: settings.loaderVersion || 'auto', installed: '0.20.1', agentMc: '1.21.11', games: ['26.3', '26.2', '1.21.11', '1.21.10'], loaders: [{ version: '0.20.1', stable: true }, { version: '0.20.0', stable: false }, { version: '0.19.3', stable: true }] }),
    versionSet: p => wait((Object.assign(settings, p), p.gameVersion ? 'Minecraft ' + p.gameVersion + ': 55 mods updated, 19 have no build yet.' : 'Fabric loader pinned to ' + p.loaderVersion + '.')),
    options: () => wait({ guiScale: 3, renderDistance: 6, simulationDistance: 5, maxFps: 260, enableVsync: false, fullscreen: true, particles: 2, renderClouds: 'false', entityShadows: false, biomeBlendRadius: 0, mipmapLevels: 0, entityDistanceScaling: 0.75, ao: false, chunkSectionFadeInTime: 0, cutoutLeaves: false, vignette: false, fovEffectScale: 0, screenEffectScale: 1 }),
    setOptions: p => wait(p), preset: n => wait(n), optimizeInfo: () => wait({ totalRamMb: 15462, refreshHz: 100, threads: 12, cpu: 'AMD Ryzen 5 7600X3D', current: { renderDistance: 6, simulationDistance: 5 }, answers: settings.autoAnswers }),
    optimize: () => wait({ changes: ['Render distance 6, simulation distance 5', 'FPS cap: unlimited, VSync off'], settings, options: {} }),
    bgList: () => wait({ current: '4JFhYXZN', shuffle: true, list: [
      ['fVaGxgZD', 'Mounts of Mayhem, Day', 'ARZFlF6E/images/2f735468c871d75f4ec8c79163c277aeac1e6ea0', true], ['4JFhYXZN', 'Cherry Grove', 'tk0q8cyJ/images/706347d2d5c07ec729914b95c491eaf013856678', true],
      ['I14gX2jJ', 'Snowy Peaks', 'tk0q8cyJ/images/eca6e2cd384de2ff9f3ff3905ba04107638d1689', false], ['NAsXAt0K', 'Coral Reef', 'tk0q8cyJ/images/4c9c4f81c16e8a8b5f16658f5a19d3789ecf8768', false],
      ['HpB8ZbWD', 'Amplified Terrain', 'tk0q8cyJ/images/76b55404b8f3eacff9159bab3da0154b7b5e6f0d', false], ['REaAsEr1', 'End City', 'tk0q8cyJ/images/51e2e68d049fb74808a475601b166eeef5b1821e', false]]
      .map(([id, name, img, sel]) => ({ id, name, source: 'Main Menu Panoramas', preview: `https://cdn.modrinth.com/data/${img}_350.webp`, mb: 18.6, installed: sel, selected: sel })) }),
    bgToggle: () => wait(null), bgUse: () => wait(null), bgShuffle: () => wait({}), bgFaces: () => wait(null),
    hudGet: () => wait({ layout: hudLayout, lunar: ['Default', 'Arena PvP', 'UHC'], screen: { width: 1920, height: 1080, guiScale: 3, W: 640, H: 360 },
      textures: Object.fromEntries(['font', 'hotbar', 'selection', 'crosshair', 'heart', 'heartBg', 'food', 'xp', 'helmet', 'chestplate', 'leggings', 'boots', 'sword', 'totem', 'pearl', 'gapple'].map(k => [k, `dev-tex/${k}.png`])) }),
    boostScan: () => wait([
      { name: 'ollama', title: 'Ollama', ramMb: 2210, cpu: 0.4, gpu: 3.1, why: 'Local AI models: can hold gigabytes of RAM and VRAM.', recommended: true },
      { name: 'RobloxPlayerBeta', title: 'Roblox', ramMb: 912, cpu: 6.2, gpu: 11.4, why: 'Another game.', recommended: true },
      { name: 'OneDrive', title: 'Microsoft OneDrive', ramMb: 140, cpu: 0.2, gpu: 0, why: 'Syncs files in the background (disk and network).', recommended: true },
      { name: 'Discord', title: 'Discord', ramMb: 540, cpu: 0.8, gpu: 0.6, why: 'Open app.', recommended: false },
      { name: 'brave', title: 'Brave Browser', ramMb: 1320, cpu: 1.9, gpu: 2.2, why: 'Open app.', recommended: false },
      { name: 'lghub', title: 'Logitech G HUB', ramMb: 180, cpu: 0.3, gpu: 0, why: 'Mouse/keyboard software: closing it can reset your DPI, polling rate or lighting.', recommended: false }], 600),
    boostClose: n => wait({ closed: n, freedMb: 3262 }, 800),
    pcStatus: () => wait({ asked: true, changed: [], items: [
      { id: 'power', title: 'High performance power plan', why: 'Stops Windows lowering CPU clocks and parking cores in the middle of a fight.', done: true },
      { id: 'gamemode', title: 'Windows Game Mode', why: 'Windows puts the game first and holds back updates and background work while you play.', done: true },
      { id: 'gamedvr', title: 'Turn off background recording', why: 'Xbox Game Bar can record your gameplay in the background all the time, which costs FPS.', done: false },
      { id: 'gpu', title: 'Run Minecraft on your fast GPU', why: 'Your PC has more than one graphics chip. This tells Windows to always give Java the high-performance one.', done: false }] }),
    pcApply: () => wait({ items: [], changed: ['gpu'], errors: [] }), pcUndo: () => wait({ items: [], changed: [] }), pcDismiss: () => wait(null),
    hudSet: l => wait(l, 10), hudReset: () => wait(hudLayout),
    hudLunar: () => wait({ layout: hudLayout, found: ['keystrokes', 'cps', 'day'] }),
    serverPing: ips => wait(ips.map((ip, i) => i === 3 ? { ip, online: false } : { ip, online: true, players: [2841, 412, 96, 0, 1530, 3][i] || 7, max: 5000, version: '1.21.11', motd: 'Practice · Duels · FFA', ms: [38, 61, 112, 0, 74, 1][i] || 20 }), 600),
    pcReport: () => wait({ tier: 'high', gpu: { name: 'AMD Radeon RX 7900 XT', vramMb: 4095 }, cpu: 'AMD Ryzen 5 7600X3D 6-Core Processor', threads: 12, ramMb: 15478, ram: [{ gb: 16, mhz: 6000 }], tips: [{ k: 'RAM', t: 'One 16 GB stick runs single-channel: a matching second stick usually adds 20-40% FPS in Minecraft.' }] }, 500),
    servers: () => wait(JSON.parse(localStorage.getItem('orbit.devServers') || 'null') || ['minemen.club', 'as.mcpvp.club', 'mazer.club', 'play.driftsmp.net', 'as.catpvp.net', 'localhost'].map(ip => ({ name: ip.split('.')[0].replace(/^as$/, 'mcpvp'), ip, icon: null }))),
    mrSearch: () => wait({ total: hits.length, hits }), mrInstalled: () => wait({ p1: 'mod' }), mrInstall: () => wait({ done: [{ file: 'x.jar' }], installed: { p1: 'mod', p0: 'mod' } }), mrRemove: () => wait({}),
    mods: () => wait(mods), modIcons: () => wait({}), toggleMod: () => wait(mods), reimport: () => wait({ mods, skipped: [] }),
    login: () => wait(null), logout: () => wait(null), lunarRunning: () => wait(true), closeLunar: () => wait(false),
    choosePack: c => wait({ settings: Object.assign(settings, { packChoice: { mods: c.mods, keepSettings: c.keepSettings, at: Date.now() } }), message: 'mock' }),
    // Party: BroadcastChannel stands in for the relay, so two preview tabs on the same origin can party up (open one with ?name=Other).
    party: (() => {
      let ch = null, cb = () => {};
      const A = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
      const fmt = s => `ORB-${s.slice(0, 5)}-${s.slice(5)}`;
      const open = code => {
        if (ch) ch.close();
        ch = new BroadcastChannel('orbit-party-' + code);
        ch.onmessage = e => cb(e.data);
        setTimeout(() => cb({ t: 'relay', up: true }), 60);
        return wait({ code });
      };
      return {
        create: () => open(fmt(Array.from(crypto.getRandomValues(new Uint8Array(10)), x => A[x & 31]).join(''))),
        join: c => { const s = String(c || '').toUpperCase().replace(/[^0-9A-Z]/g, '').replace(/^ORB(?=.{10}$)/, ''); return s.length === 10 ? open(fmt(s)) : Promise.reject(new Error("That isn't a party code. It looks like ORB-7KQ2X-M4PZT.")); },
        leave: () => { if (ch) ch.close(); ch = null; return wait(null, 5); },
        send: m => { if (ch) ch.postMessage({ ...m, at: Date.now() }); return wait(true, 5); },
        state: snap => { window.orbitPartyFile = snap; return wait(true, 5); },
        onMessage: f => { cb = f; },
      };
    })(),
    launch: () => wait({ started: true }), kill: () => wait(null), open: () => wait(null), window: () => {}, on: () => {},
  };
}

// preview only: ?tab=play opens a tab after load, ?shot hides system banners (for 1:1 headless screenshots)
window.addEventListener('load', () => setTimeout(() => {
  const q = new URLSearchParams(location.search);
  if (q.has('shot')) document.body.classList.add('reduce-motion');
  if (q.get('tab')) document.querySelector(`.tab[data-tab="${q.get('tab')}"]`)?.click();
  if (q.has('shot')) { document.getElementById('lunarBanner')?.style.setProperty('display', 'none'); document.body.classList.add('reduce-motion'); document.querySelectorAll('.stagger, .slide-in').forEach(e => e.classList.remove('stagger', 'slide-in')); }
}, 800));
