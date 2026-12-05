'use strict';
// Owner tool: makes a rare Orbit cape code for one player, who pastes it into Orbit's Skins page.
// Run: node --use-system-ca scripts/grant-cape.js <player name or UUID> <founder|glacier|aurora>
// The code only works on that player's account. The signing key is
// %USERPROFILE%\.orbit-owner\cape-signing-key.pem: keep it private and backed up, never ship it.
const { CATALOG, ownerKey, makeCode, recordGrant } = require('../src/capes');

(async () => {
  const [who, cape] = process.argv.slice(2);
  const idx = CATALOG.findIndex(c => c.id === cape && c.rare);
  if (!who || idx < 0) throw new Error(`usage: grant-cape.js <player name or UUID> <${CATALOG.filter(c => c.rare).map(c => c.id).join('|')}>`);
  let uuid = who.replace(/-/g, '').toLowerCase();
  if (!/^[0-9a-f]{32}$/.test(uuid)) {
    const r = await fetch(`https://api.mojang.com/users/profiles/minecraft/${encodeURIComponent(who)}`);
    if (!r.ok) throw new Error(`No Minecraft account is called ${who} (HTTP ${r.status}).`);
    uuid = (await r.json()).id;
  }
  const key = ownerKey();
  if (!key) throw new Error('No Orbit signing key on this PC (see the top of this file).');
  const code = makeCode(key, uuid, cape);
  recordGrant({ name: who, uuid, cape, code, at: Date.now() });   // shows up in Orbit's owner panel
  console.log(`${CATALOG[idx].name} for ${who} (${uuid}):`);
  console.log(code);
})().catch(e => { console.error(e.message); process.exit(1); });
