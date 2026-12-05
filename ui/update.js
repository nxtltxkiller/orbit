'use strict';
// Tune > Launcher > Updates: a manual "Check for update" button and the private update key.
(() => {
  const $ = id => document.getElementById(id);
  const u = window.orbit && window.orbit.update;
  if (!u || !$('updNow')) return;
  const hint = has => { $('updKeyHint').textContent = has ? 'Update key saved on this PC. Clear the box and Save to remove it.' : "Orbit updates itself on start. If the owner made updates private, paste the key they sent you once."; };
  u.hasKey().then(hint).catch(() => {});
  $('updNow').addEventListener('click', async () => {
    $('updNow').disabled = true; $('updMsg').textContent = 'Checking...';
    try { $('updMsg').textContent = (await u.now()) || 'Done.'; } catch (e) { $('updMsg').textContent = e.message.replace(/^Error invoking remote method '[^']+': (Error: )?/, ''); }
    $('updNow').disabled = false;
  });
  $('updKeySave').addEventListener('click', async () => {
    try { hint(await u.setKey($('updKey').value)); $('updKey').value = ''; $('updMsg').textContent = 'Saved.'; }
    catch (e) { $('updMsg').textContent = e.message.replace(/^Error invoking remote method '[^']+': (Error: )?/, ''); }
  });
})();
