'use strict';
// Support page: players send questions, ideas and bug reports to the Orbit owner (sealed for the owner only);
// on the owner's PC the same page is the inbox, with a reply box under each message.
(() => {
  const $ = id => document.getElementById(id);
  const api = window.orbit && window.orbit.support;
  if (!api) return;
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const when = t => new Date(t).toLocaleString([], { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });
  const KIND = { question: 'Question', idea: 'Suggestion', bug: 'Bug' };
  const say = (m, k) => (window.toast ? window.toast(m, k) : console.log(m));

  function render(s) {
    if (!s) return;
    const owner = s.owner;
    $('spForm').classList.toggle('hidden', owner);
    $('spKicker').textContent = owner ? 'Owner inbox' : 'Support';
    $('spTitle').textContent = owner ? `${s.inbox.length} message${s.inbox.length === 1 ? '' : 's'} from players` : 'Ask anything, suggest anything';
    $('spSub').textContent = owner ? 'Questions, ideas and bug reports sent to you from Orbit. Reply under any of them: it goes back to that player only.'
      : 'Questions, ideas for Orbit, or something broken: it goes straight to the Orbit owner, encrypted so only they can read it. Replies show up here.';
    $('spListHead').textContent = owner ? 'Inbox' : 'Your messages';
    const list = owner ? s.inbox : s.mine;
    const box = $('spList');
    box.replaceChildren();
    if (!list.length) box.innerHTML = `<div class="sp-empty">${owner ? 'Nothing yet. Messages from players land here.' : 'Nothing sent yet.'}</div>`;
    for (const t of list) {
      const card = document.createElement('div');
      card.className = 'sp-card glass';
      card.innerHTML = `<div class="sp-card-head"><span class="sp-kind ${esc(t.kind)}">${KIND[t.kind] || 'Question'}</span>${owner ? `<b>${esc(t.name)}</b>` : ''}<span class="sp-when">${when(t.at)}</span></div>
        <p class="sp-text">${esc(t.text)}</p>
        <div class="sp-replies">${t.replies.map(r => `<div class="sp-reply ${r.me ? 'mine' : ''}"><span>${r.me || !owner ? (r.me ? 'You' : 'Orbit owner') : esc(t.name)}</span>${esc(r.text)}</div>`).join('')}</div>`;
      if (owner) {
        const f = document.createElement('form');
        f.className = 'sp-reply-form';
        f.innerHTML = '<input maxlength="1500" placeholder="Reply..."><button class="btn small primary">Reply</button>';
        f.onsubmit = async e => { e.preventDefault(); const i = f.querySelector('input'); try { render(await api.reply(t.id, i.value)); say('Reply sent', 'good'); } catch (err) { say(err.message, 'error'); } };
        card.append(f);
      } else if (!t.replies.length) card.insertAdjacentHTML('beforeend', '<div class="sp-wait">Waiting for a reply</div>');
      box.append(card);
    }
  }
  $('spText').addEventListener('input', () => { $('spCount').textContent = `${$('spText').value.length} / 1500`; });
  $('spForm').addEventListener('submit', async e => {
    e.preventDefault();
    const kind = (document.querySelector('input[name=spKind]:checked') || {}).value || 'question';
    try { render(await api.send(kind, $('spText').value)); $('spText').value = ''; $('spCount').textContent = '0 / 1500'; say('Sent to the Orbit owner', 'good'); }
    catch (err) { say(err.message, 'error'); }
  });
  window.orbit.on('chat:support', render);
  document.addEventListener('orbit:tab', e => { if (e.detail === 'support') api.state().then(render).catch(() => {}); });
  api.state().then(render).catch(() => {});
})();
