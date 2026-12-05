'use strict';
// Party + voice chat, Valorant style: up to 5 players share an invite code, stand beside you on the Play page,
// and talk over a WebRTC mesh (audio only, browser to browser). Signalling goes through the main process
// (src/party.js: sealed messages on the public relay) because the page's CSP allows no network of its own.
// Uses app.js globals: S, api, h, toast, guard, startGame. Owns #partyDock and #partyLineup.
(() => {
  if (!window.orbit || !api.party) return;
  const el = id => document.getElementById(id);
  const MAX = 5, BEAT = 15000, GONE = 45000;
  const RTC = { iceServers: [{ urls: 'stun:stun.l.google.com:19302' }] };
  const ID_RE = /^[0-9a-f]{16}$/;
  const SKIN_RE = /^https:\/\/textures\.minecraft\.net\/texture\/[0-9a-f]{16,96}$/i;
  const rid = () => Array.from(crypto.getRandomValues(new Uint8Array(8)), b => b.toString(16).padStart(2, '0')).join('');

  // ------------------------------------------------------------------ prefs (this PC only)
  const LS = k => 'orbit.party.' + k;
  const pref = {
    ptt: localStorage.getItem(LS('ptt')) === '1',
    key: localStorage.getItem(LS('key')) || 'KeyV',
    follow: localStorage.getItem(LS('follow')) !== '0',
    vol: (() => { try { return JSON.parse(localStorage.getItem(LS('vol')) || '{}'); } catch { return {}; } })(),
  };
  const savePref = () => {
    localStorage.setItem(LS('ptt'), pref.ptt ? '1' : '0'); localStorage.setItem(LS('key'), pref.key);
    localStorage.setItem(LS('follow'), pref.follow ? '1' : '0'); localStorage.setItem(LS('vol'), JSON.stringify(pref.vol));
  };
  const keyName = code => code.replace(/^Key|^Digit/, '').replace(/^Arrow/, '').replace(/Left$|Right$/, m => ' ' + m[0]);

  // ------------------------------------------------------------------ state
  const P = {
    code: '', id: '', since: 0, created: false, relayUp: false, members: new Map(),
    mic: null, micMeter: null, micErr: '', muted: false, deaf: false, pttDown: false, capture: false,
    busy: false, err: '', lastPlay: null, leader: '', lineKey: '', dragging: false, ctx: null,
  };

  function me() {
    const a = S.account, offline = S.mode === 'offline' || !a;
    const name = offline ? (S.settings.offlineName || 'Player') : a.name;
    return { name, uuid: offline ? '' : (a.uuid || ''), skin: offline || !a.skinUrl ? '' : a.skinUrl, slim: !offline && !!a.slim, tier: (el('nametag') || {}).dataset?.tier || '' };
  }
  // Everything a peer says about itself is untrusted: names and skins end up in the DOM and in CSS url()s.
  const clean = m => ({
    name: String(m.name || '').replace(/[^\w .-]/g, '').slice(0, 16) || 'Player',
    uuid: /^[0-9a-f]{32}$|^[0-9a-f-]{36}$/i.test(m.uuid || '') ? m.uuid : '',
    skin: SKIN_RE.test(m.skin || '') ? m.skin : '',
    slim: !!m.slim,
    tier: /^[A-Z]{1,3}\d?$/.test(m.tier || '') ? m.tier : '',
    since: Number.isFinite(+m.since) ? +m.since : Date.now(),
  });
  const face = (uuid, name) => `https://mc-heads.net/avatar/${encodeURIComponent(uuid || name)}/64`;
  const volKey = m => m.uuid || m.name;

  // Leader = whoever has been in the party longest; when they leave, the next one is leader on every PC at once.
  const roster = () => [{ id: P.id, since: P.since, self: true, speaking: P.speaking, ...me() }, ...P.members.values()]
    .sort((a, b) => a.since - b.since || (a.id < b.id ? -1 : 1));
  const leaderId = () => roster()[0].id;

  const send = msg => api.party.send({ ...msg, f: P.id }).catch(e => console.warn('[party] send failed:', e.message || e));
  const hello = (to, ask) => send({ t: 'hello', ...(to ? { to } : {}), ...(ask ? { ask: 1 } : {}), since: P.since, ...me() });
  const sendState = () => send({ t: 'state', muted: P.muted || P.deaf || !P.mic, deaf: P.deaf });

  // ------------------------------------------------------------------ audio
  const actx = () => {
    if (!P.ctx) P.ctx = new AudioContext();
    if (P.ctx.state === 'suspended') P.ctx.resume().catch(() => {});
    return P.ctx;
  };
  function meter(stream) {
    const ctx = actx(), src = ctx.createMediaStreamSource(stream), an = ctx.createAnalyser();
    an.fftSize = 512; src.connect(an);
    const buf = new Uint8Array(an.fftSize);
    return {
      level() { an.getByteTimeDomainData(buf); let s = 0; for (const v of buf) { const x = (v - 128) / 128; s += x * x; } return Math.sqrt(s / buf.length); },
      stop() { try { src.disconnect(); } catch {} },
    };
  }
  const micTrack = () => (P.mic ? P.mic.getAudioTracks()[0] || null : null);
  function applyMic() {
    const t = micTrack();
    if (t) t.enabled = !P.muted && !P.deaf && (!pref.ptt || P.pttDown);
  }
  function applyVol(m) {
    if (!m.audio) return;
    m.audio.volume = Math.max(0, Math.min(1, m.vol));
    m.audio.muted = P.deaf;
  }
  async function getMic() {
    P.micErr = '';
    if (P.mic) { P.mic.getTracks().forEach(t => t.stop()); P.mic = null; }
    if (P.micMeter) { P.micMeter.stop(); P.micMeter = null; }
    try {
      P.mic = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }, video: false });
      if (!P.code) { P.mic.getTracks().forEach(t => t.stop()); P.mic = null; return; }   // left while the prompt was up
      P.micMeter = meter(P.mic);
    } catch (e) {
      P.mic = null;
      P.micErr = e && e.name === 'NotAllowedError'
        ? 'Microphone blocked. Turn on Windows Settings > Privacy & security > Microphone > "Let desktop apps access your microphone", then press Retry.'
        : e && e.name === 'NotFoundError' ? 'No microphone found. Plug one in and press Retry.'
        : `Your microphone could not start${e && e.message ? ' (' + e.message + ')' : ''}. Another app may be holding it.`;
    }
    applyMic();
    for (const m of P.members.values()) {
      const tr = m.pc && m.pc.getTransceivers()[0];
      if (tr && tr.sender && m.pc.signalingState !== 'closed') tr.sender.replaceTrack(micTrack()).catch(() => {});
    }
    if (P.code) sendState();
    render();
  }

  // ------------------------------------------------------------------ WebRTC mesh
  // The member with the smaller id always makes the offer, so two people never offer to each other at once.
  // Offers/answers go out once ICE gathering finishes (or after 2 s): one relay message instead of a dozen;
  // any candidate found later still goes out as its own 'ice' message.
  const offerer = m => P.id < m.id;
  const gathered = pc => new Promise(resolve => {
    if (pc.iceGatheringState === 'complete') return resolve();
    const t = setTimeout(resolve, 2000);
    pc.addEventListener('icegatheringstatechange', () => { if (pc.iceGatheringState === 'complete') { clearTimeout(t); resolve(); } });
  });
  function closePc(m) {
    if (m.pc) { m.pc.onconnectionstatechange = m.pc.onicecandidate = m.pc.ontrack = null; try { m.pc.close(); } catch {} }
    m.pc = null;
    clearTimeout(m.discoTimer);
  }
  function newPc(m, sid) {
    closePc(m);
    const pc = new RTCPeerConnection(RTC);
    Object.assign(m, { pc, sid, cands: [], sent: false, offerAt: Date.now() });
    pc.onicecandidate = e => { if (e.candidate && m.pc === pc && m.sent) send({ t: 'ice', to: m.id, sid, c: e.candidate.toJSON() }); };
    pc.ontrack = e => attach(m, e.streams[0] || new MediaStream([e.track]));
    pc.onconnectionstatechange = () => onConn(m, pc);
    return pc;
  }
  async function offer(m, mode) {   // mode: 'new' = fresh connection, 'restart' = ICE restart on the same one
    try {
      let pc = m.pc;
      if (!pc || mode === 'new') {
        pc = newPc(m, rid());
        const tr = pc.addTransceiver('audio', { direction: 'sendrecv' });
        await tr.sender.replaceTrack(micTrack());
      }
      m.sent = false; m.offerAt = Date.now();
      await pc.setLocalDescription(await pc.createOffer(mode === 'restart' ? { iceRestart: true } : undefined));
      await gathered(pc);
      if (m.pc !== pc) return;
      m.sent = true;
      send({ t: 'offer', to: m.id, sid: m.sid, sdp: pc.localDescription.sdp });
    } catch (e) { console.warn('[party] offer failed:', e); }
  }
  async function onOffer(m, msg) {
    try {
      let pc = m.pc;
      if (!pc || m.sid !== msg.sid) pc = newPc(m, String(msg.sid || ''));
      await pc.setRemoteDescription({ type: 'offer', sdp: String(msg.sdp || '') });
      const tr = pc.getTransceivers()[0];
      if (tr) { tr.direction = 'sendrecv'; await tr.sender.replaceTrack(micTrack()); }
      flush(m);
      m.sent = false;
      await pc.setLocalDescription(await pc.createAnswer());
      await gathered(pc);
      if (m.pc !== pc) return;
      m.sent = true;
      send({ t: 'answer', to: m.id, sid: m.sid, sdp: pc.localDescription.sdp });
    } catch (e) { console.warn('[party] answer failed:', e); }
  }
  async function onAnswer(m, msg) {
    const pc = m.pc;
    if (!pc || msg.sid !== m.sid || pc.signalingState !== 'have-local-offer') return;
    try { await pc.setRemoteDescription({ type: 'answer', sdp: String(msg.sdp || '') }); flush(m); } catch (e) { console.warn('[party] bad answer:', e); }
  }
  function onIce(m, msg) {
    if (!m.pc || msg.sid !== m.sid || !msg.c) return;
    if (!m.pc.remoteDescription) m.cands.push(msg.c);
    else m.pc.addIceCandidate(msg.c).catch(() => {});
  }
  function flush(m) { for (const c of m.cands.splice(0)) m.pc.addIceCandidate(c).catch(() => {}); }
  function onConn(m, pc) {
    if (m.pc !== pc) return;
    const st = pc.connectionState;
    clearTimeout(m.discoTimer);
    if (st === 'connected') m.restarts = 0;
    else if (st === 'failed' && offerer(m)) { m.restarts = (m.restarts || 0) + 1; offer(m, m.restarts <= 2 ? 'restart' : 'new'); }
    else if (st === 'disconnected' && offerer(m)) m.offerAt = Date.now(), m.discoTimer = setTimeout(() => { if (m.pc === pc && pc.connectionState === 'disconnected') offer(m, 'restart'); }, 4000);
    render();
  }
  function attach(m, stream) {
    if (m.stream === stream) return;
    m.stream = stream;
    if (!m.audio) { m.audio = new Audio(); m.audio.autoplay = true; }
    m.audio.srcObject = stream;
    applyVol(m);
    m.audio.play().catch(() => {});
    if (m.meter) m.meter.stop();
    m.meter = meter(stream);
  }
  function drop(m, why) {
    closePc(m);
    if (m.meter) m.meter.stop();
    if (m.audio) { m.audio.pause(); m.audio.srcObject = null; }
    P.members.delete(m.id);
    if (why) toast(`${m.name} ${why === 'gone' ? 'lost connection' : 'left the party'}.`);
    render();
  }

  // ------------------------------------------------------------------ messages
  api.party.onMessage(msg => {
    if (!msg || typeof msg !== 'object') return;
    if (msg.t === 'relay') {
      const was = P.relayUp;
      P.relayUp = !!msg.up;
      if (P.relayUp && !was && P.code && P.id) { hello(); sendState(); }   // (re)connected: say who we are again
      renderDock();
      return;
    }
    if (!P.code || !ID_RE.test(msg.f || '') || msg.f === P.id) return;
    if (msg.to && msg.to !== P.id) return;
    let m = P.members.get(msg.f);
    if (msg.t === 'leave') { if (m) drop(m, 'left'); return; }
    if (msg.t === 'hello') {
      const info = clean(msg);
      if (!m) {
        const rank = roster().filter(x => x.since < info.since || (x.since === info.since && x.id < msg.f)).length;
        if (rank >= MAX) return;   // the party is full: they'll see it and leave
        m = { id: msg.f, ...info, vol: pref.vol[info.uuid || info.name] ?? 1, muted: false, deaf: false, pc: null, cands: [] };
        P.members.set(msg.f, m);
        if (info.since > P.since) toast(`${m.name} joined the party.`);
      } else Object.assign(m, info);
      m.seen = Date.now();
      if (!msg.to || msg.ask) hello(m.id);   // a newcomer (or someone who lost track): tell them about us
      if (roster().findIndex(x => x.self) >= MAX) { leave(); P.err = 'That party is full (5 players).'; render(); return; }
      if (!m.pc && offerer(m)) offer(m, 'new');
      render();
      return;
    }
    if (!m) { hello(msg.f, true); return; }   // someone we missed: ask who they are
    m.seen = Date.now();
    if (msg.t === 'state') { m.muted = !!msg.muted; m.deaf = !!msg.deaf; render(); }
    else if (msg.t === 'offer') onOffer(m, msg);
    else if (msg.t === 'answer') onAnswer(m, msg);
    else if (msg.t === 'ice') onIce(m, msg);
    else if (msg.t === 'play') onPlay(m, msg);
  });

  // heartbeat, dropping the silent, and reconnecting anyone whose connection never came up
  setInterval(() => {
    if (!P.code) return;
    const now = Date.now();
    for (const m of [...P.members.values()]) {
      if (now - m.seen > GONE) { drop(m, 'gone'); continue; }
      const st = m.pc ? m.pc.connectionState : 'none';
      if (offerer(m) && (st === 'none' || st === 'closed' || (st !== 'connected' && now - m.offerAt > 20000))) offer(m, 'new');   // offerAt is reset on every (re)offer and disconnect
    }
    if (now - (P.beatAt || 0) >= BEAT - 500) { P.beatAt = now; sendState(); pushState(true); }
  }, 5000);

  // speaking rings: one analyser per stream, ~12 checks a second
  setInterval(() => {
    if (!P.code) return;
    const now = performance.now();
    const check = (who, lvl) => {
      if (lvl > 0.025) who.loudAt = now;
      const on = now - (who.loudAt || -1e9) < 280;
      if (on !== !!who.speaking) { who.speaking = on; document.querySelectorAll(`[data-pid="${who.id}"]`).forEach(n => n.classList.toggle('talking', on)); if (who === P) el('nametag').classList.toggle('party-talking', on); pushState(); }
    };
    const t = micTrack();
    check(P, P.micMeter && t && t.enabled ? P.micMeter.level() : 0);
    for (const m of P.members.values()) check(m, m.meter && !P.deaf ? m.meter.level() * Math.max(0.05, m.vol) : 0);
  }, 80);

  // ------------------------------------------------------------------ play together
  const SERVER_RE = /^[a-zA-Z0-9.-]{1,253}(:\d{1,5})?$/;
  el('playBtn').addEventListener('click', () => {
    if (!P.code || !P.members.size || leaderId() !== P.id || S.running || el('playBtn').classList.contains('busy')) return;
    send({ t: 'play', server: window.orbitHomeTarget || '' });
  }, true);   // capture: runs before app.js starts the launch
  function onPlay(m, msg) {
    if (m.id !== leaderId()) return;
    const server = SERVER_RE.test(msg.server || '') ? msg.server : '';
    P.lastPlay = { name: m.name, server, at: Date.now() };
    toast(`${m.name} is joining ${server || 'the main menu'}.`);
    render();
    if (!pref.follow || S.running || el('playBtn').classList.contains('busy')) return;
    window.orbitHomeTarget = server;
    guard(() => startGame(false, server));
  }

  // ------------------------------------------------------------------ join / leave
  async function enter(code) {
    if (P.busy) return;
    P.busy = true; P.err = ''; render();
    try {
      const saved = JSON.parse(sessionStorage.getItem(LS('cur')) || 'null');
      const keep = code && saved && saved.code === code;   // a reload: keep our place in the line
      P.relayUp = false;
      const res = code ? await api.party.join(code) : await api.party.create();
      Object.assign(P, { code: res.code, id: rid(), since: keep ? saved.since : Date.now(), created: !code, lastPlay: null });
      sessionStorage.setItem(LS('cur'), JSON.stringify({ code: P.code, since: P.since }));
      actx();
      if (P.relayUp) { hello(); sendState(); }
      getMic();
    } catch (e) {
      P.err = String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
    }
    P.busy = false;
    render();
  }
  function leave() {
    if (!P.code) return;
    send({ t: 'leave' });
    for (const m of [...P.members.values()]) drop(m);
    api.party.leave().catch(() => {});
    if (P.mic) P.mic.getTracks().forEach(t => t.stop());
    if (P.micMeter) P.micMeter.stop();
    Object.assign(P, { code: '', id: '', sentState: '', mic: null, micMeter: null, micErr: '', speaking: false, lastPlay: null, relayUp: false });
    el('nametag').classList.remove('party-talking');
    sessionStorage.removeItem(LS('cur'));
    render();
  }
  window.addEventListener('beforeunload', () => { if (P.code) send({ t: 'leave' }); });

  // ------------------------------------------------------------------ keys: push-to-talk
  const typing = t => t && t.closest && t.closest('input, textarea, select, [contenteditable]');
  document.addEventListener('keydown', e => {
    if (P.capture) {
      e.preventDefault(); e.stopPropagation();
      if (e.code !== 'Escape') { pref.key = e.code; savePref(); }
      P.capture = false; render();
      return;
    }
    if (!P.code || !pref.ptt || e.code !== pref.key || e.repeat || typing(e.target)) return;
    P.pttDown = true; applyMic();
  }, true);
  document.addEventListener('keyup', e => { if (e.code === pref.key && P.pttDown) { P.pttDown = false; applyMic(); } });
  window.addEventListener('blur', () => { if (P.pttDown) { P.pttDown = false; applyMic(); } });

  // ------------------------------------------------------------------ UI bits
  const ico = (d, cls = '') => {
    const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('aria-hidden', 'true'); s.setAttribute('class', 'pi ' + cls);
    for (const p of [].concat(d)) { const e = document.createElementNS('http://www.w3.org/2000/svg', 'path'); e.setAttribute('d', p); s.append(e); }
    return s;
  };
  const I = {
    party: ['M16 20v-1.5a4 4 0 0 0-4-4H7a4 4 0 0 0-4 4V20', 'M9.5 11a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7', 'M21 20v-1.5a4 4 0 0 0-3-3.87', 'M15.5 4.13a3.5 3.5 0 0 1 0 6.74'],
    mic: ['M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z', 'M5 11a7 7 0 0 0 14 0', 'M12 18v3'],
    micOff: ['M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z', 'M5 11a7 7 0 0 0 14 0', 'M12 18v3', 'M4 4l16 16'],
    deaf: ['M4 15v-3a8 8 0 0 1 16 0v3', 'M4 15h3v5H4z', 'M17 15h3v5h-3z'],
    deafOff: ['M4 15v-3a8 8 0 0 1 16 0v3', 'M4 15h3v5H4z', 'M17 15h3v5h-3z', 'M3 3l18 18'],
    crown: 'M4 8l4 4 4-6 4 6 4-4-1.5 10h-13z',
    copy: ['M9 9h11v11H9z', 'M5 15H4V4h11v1'],
    leave: ['M14 4h5v16h-5', 'M10 16l-4-4 4-4', 'M6 12h10'],
    vol: ['M4 9v6h4l5 4V5L8 9z', 'M16.5 8.5a5 5 0 0 1 0 7'],
    key: ['M3 7h18v10H3z', 'M7 11h.01M11 11h.01M15 11h.01M8 14h8'],
  };
  const dock = el('partyDock'), lineup = el('partyLineup');
  const tags = h('div', { class: 'party-tags', 'aria-hidden': 'true' });   // name tags sit above your model, the bodies behind it
  if (lineup) lineup.after(tags);
  const btn = h('button', { type: 'button', class: 'pd-btn', 'aria-haspopup': 'dialog', 'aria-expanded': 'false', title: 'Party', onclick: () => setOpen(!dock.classList.contains('open')) });
  const pop = h('div', { class: 'pd-pop', role: 'dialog', 'aria-label': 'Party' });
  const codeIn = h('input', { class: 'pd-input', type: 'text', placeholder: 'ORB-XXXXX-XXXXX', maxlength: '20', spellcheck: 'false', autocomplete: 'off', 'aria-label': 'Party code',
    onkeydown: e => { if (e.key === 'Enter') enter(codeIn.value.trim()); } });
  dock.append(btn, pop);
  function setOpen(on) {
    dock.classList.toggle('open', on);
    btn.setAttribute('aria-expanded', String(on));
    if (on) { renderPop(); if (!P.code) setTimeout(() => codeIn.focus(), 30); }
  }
  document.addEventListener('pointerdown', e => { if (dock.classList.contains('open') && !dock.contains(e.target)) setOpen(false); });
  document.addEventListener('keydown', e => { if (e.key === 'Escape' && dock.classList.contains('open') && !P.capture) setOpen(false); });
  pop.addEventListener('pointerdown', e => { if (e.target.type === 'range') P.dragging = true; });
  document.addEventListener('pointerup', () => { if (P.dragging) { P.dragging = false; if (P.dirty) renderPop(); } });

  function render() {
    const lead = P.code ? leaderId() : '';
    if (P.code && P.leader && lead !== P.leader && P.leader !== P.id && !P.members.has(P.leader)) toast(lead === P.id ? 'You are the party leader now.' : `${(P.members.get(lead) || {}).name} is the party leader now.`);
    P.leader = lead;
    renderDock(); renderLineup(); pushState();
  }
  // The roster for the game (main process writes it to the instance's config/orbit/party.json).
  function pushState(force) {
    if (!P.code || !api.party.state) return;
    const lead = leaderId();
    const members = roster().slice(0, MAX).map(m => ({ id: m.id, name: m.name, uuid: m.uuid, skin: m.skin, slim: m.slim, leader: m.id === lead, me: !!m.self,
      muted: m.self ? (P.muted || P.deaf || !P.mic) : !!(m.muted || m.deaf), speaking: !!m.speaking }));
    const snap = JSON.stringify(members);
    if (!force && snap === P.sentState) return;
    P.sentState = snap;
    api.party.state({ members }).catch(() => {});
  }
  function renderDock() {
    const r = P.code ? roster() : [];
    btn.classList.toggle('in', !!P.code);
    btn.classList.toggle('muted', !!P.code && (P.muted || P.deaf || !P.mic));
    btn.replaceChildren(...(P.code
      ? [h('span', { class: 'pd-faces' }, ...r.slice(0, MAX).map(m => h('img', { class: 'pd-face' + (m.speaking ? ' talking' : ''), 'data-pid': m.id, alt: '', src: face(m.uuid, m.name) }))),
         h('span', { class: 'pd-count num' }, `${r.length}/${MAX}`),
         P.muted || P.deaf || !P.mic ? ico(P.deaf ? I.deafOff : I.micOff, 'pd-state') : null]
      : [ico(I.party), h('span', { class: 'pd-label' }, 'Party')]).filter(Boolean));
    if (dock.classList.contains('open')) renderPop();
  }

  function row(m, lead) {
    const self = !!m.self, st = self ? 'self' : m.pc ? m.pc.connectionState : 'new';
    const status = self ? (P.deaf ? 'Deafened' : P.muted || !P.mic ? 'Mic off' : pref.ptt ? `Push to talk · ${keyName(pref.key)}` : 'Voice on')
      : st === 'connected' ? (m.deaf ? 'Deafened' : m.muted ? 'Mic off' : 'In voice')
      : st === 'failed' ? "Can't reach them (strict network)" : 'Connecting voice…';
    const vol = self ? null : h('input', { type: 'range', class: 'pd-vol', min: '0', max: '100', value: String(Math.round(m.vol * 100)), 'aria-label': `${m.name} volume`,
      oninput: e => { m.vol = e.target.value / 100; applyVol(m); pref.vol[volKey(m)] = m.vol; savePref(); e.target.style.setProperty('--fill', e.target.value + '%'); } });
    if (vol) vol.style.setProperty('--fill', Math.round(m.vol * 100) + '%');
    return h('div', { class: 'pd-row' + (self ? ' self' : '') + (st === 'connected' || self ? '' : ' pending') },
      h('span', { class: 'pd-av' + (m.speaking ? ' talking' : ''), 'data-pid': m.id }, h('img', { alt: '', src: face(m.uuid, m.name) })),
      h('div', { class: 'pd-who' },
        h('div', { class: 'pd-name' }, m.id === lead ? ico(I.crown, 'pd-crown') : null, h('span', {}, m.name), self ? h('span', { class: 'pd-you' }, 'You') : null,
          m.tier ? h('span', { class: 'pd-tier num' }, m.tier) : null),
        vol ? h('div', { class: 'pd-volrow' }, ico(I.vol, 'pd-volico'), vol) : h('div', { class: 'pd-sub' }, status),
        vol && st !== 'connected' ? h('div', { class: 'pd-sub' }, status) : null),
      (self ? (P.muted || P.deaf || !P.mic) : m.muted || m.deaf) ? ico(m.deaf || (self && P.deaf) ? I.deafOff : I.micOff, 'pd-mute') : null);
  }

  function renderPop() {
    if (P.dragging) { P.dirty = true; return; }
    P.dirty = false;
    if (!P.code) {
      pop.replaceChildren(   // ('' when there's no error: replaceChildren would print null)
        h('div', { class: 'pd-head' }, h('div', {}, h('div', { class: 'pd-title' }, 'Party'), h('div', { class: 'pd-hint' }, 'Voice chat with up to 4 friends. Play together.'))),
        h('button', { type: 'button', class: 'pd-primary', disabled: P.busy, onclick: () => enter('') }, ico(I.party), P.busy ? 'Starting…' : 'Create party'),
        h('div', { class: 'pd-or' }, h('span', {}, 'or join with a code')),
        h('div', { class: 'pd-join' }, codeIn, h('button', { type: 'button', class: 'pd-btn2', disabled: P.busy, onclick: () => enter(codeIn.value.trim()) }, 'Join')),
        P.err ? h('div', { class: 'pd-err', role: 'alert' }, P.err) : '');
      return;
    }
    const r = roster(), lead = r[0].id, iLead = lead === P.id;
    const copy = h('button', { type: 'button', class: 'pd-copy', title: 'Copy invite code', 'aria-label': 'Copy invite code',
      onclick: () => navigator.clipboard.writeText(P.code).then(() => { copy.classList.add('done'); copy.lastChild.textContent = 'Copied'; setTimeout(() => { copy.classList.remove('done'); copy.lastChild.textContent = 'Copy'; }, 1400); }, () => toast('Could not copy. Select the code and press Ctrl+C.', 'error')) },
      ico(I.copy), h('span', {}, 'Copy'));
    const tog = (on, label, icon, onclick, title) => h('button', { type: 'button', class: 'pd-tog' + (on ? ' on' : ''), 'aria-pressed': String(on), title, onclick }, ico(icon), h('span', {}, label));
    pop.replaceChildren(...[
      h('div', { class: 'pd-head' },
        h('div', {}, h('div', { class: 'pd-title' }, 'Party ', h('span', { class: 'pd-n num' }, `${r.length}/${MAX}`)),
          h('div', { class: 'pd-hint' }, !P.relayUp ? 'Connecting to the relay…' : iLead ? 'You lead: when you press Play, the party follows.' : `${(P.members.get(lead) || {}).name} leads the party.`)),
        h('button', { type: 'button', class: 'pd-leave', title: 'Leave party', onclick: leave }, ico(I.leave), h('span', {}, 'Leave'))),
      h('div', { class: 'pd-code' }, h('div', {}, h('div', { class: 'pd-lbl' }, 'Invite code'), h('div', { class: 'pd-codetext num', 'aria-label': 'Invite code' }, P.code)), copy),
      P.micErr ? h('div', { class: 'pd-err', role: 'alert' }, P.micErr, ' You can still hear the party. ', h('button', { type: 'button', class: 'pd-link', onclick: getMic }, 'Retry')) : null,
      h('div', { class: 'pd-list' }, ...r.map(m => row(m, lead))),
      r.length === 1 ? h('div', { class: 'pd-empty' }, P.created ? 'Send the code to a friend. They paste it into Party > Join.' : 'Nobody here yet. Check the code with whoever sent it.') : null,
      h('div', { class: 'pd-ctrls' },
        tog(P.muted || !P.mic, P.muted || !P.mic ? 'Muted' : 'Mic', P.muted || !P.mic ? I.micOff : I.mic, () => { if (!P.mic) return getMic(); P.muted = !P.muted; applyMic(); sendState(); render(); }, 'Mute your microphone'),
        tog(P.deaf, P.deaf ? 'Deafened' : 'Deafen', P.deaf ? I.deafOff : I.deaf, () => { P.deaf = !P.deaf; P.members.forEach(applyVol); applyMic(); sendState(); render(); }, 'Mute everyone and your mic'),
        tog(pref.ptt, 'Push to talk', I.key, () => { pref.ptt = !pref.ptt; P.pttDown = false; savePref(); applyMic(); render(); }, 'Talk only while the key is held (Orbit window focused)')),
      pref.ptt ? h('div', { class: 'pd-pttrow' }, h('span', {}, 'Talk key'), h('button', { type: 'button', class: 'pd-key' + (P.capture ? ' wait' : ''), onclick: () => { P.capture = true; render(); } }, P.capture ? 'Press a key…' : keyName(pref.key)),
        h('span', { class: 'pd-note' }, 'Works while Orbit is focused')) : null,
      !iLead ? h('label', { class: 'pd-switch' }, h('span', {}, h('b', {}, 'Follow leader'), h('small', {}, 'Launch and join their server when they press Play')),
        (() => { const c = h('input', { type: 'checkbox', onchange: e => { pref.follow = e.target.checked; savePref(); } }); c.checked = pref.follow; return c; })(), h('i', { 'aria-hidden': 'true' })) : null,
      P.lastPlay ? h('div', { class: 'pd-play' }, `${P.lastPlay.name} joined ${P.lastPlay.server || 'the main menu'}`) : null,
    ].filter(Boolean));
  }

  // ------------------------------------------------------------------ lineup beside your model
  // Two on your left, two on your right, ~70% of your height, standing on the same floor line.
  function renderLineup() {
    if (!lineup) return;
    const others = P.code ? roster().filter(x => !x.self).slice(0, MAX - 1) : [];
    const stage = el('stage'), H = stage.clientHeight, col = lineup.parentElement;
    lineup.classList.toggle('on', others.length > 0);
    if (!others.length || !H) { if (!others.length) { lineup.replaceChildren(); tags.replaceChildren(); P.lineKey = ''; } return; }
    const lead = leaderId();
    const key = others.map(m => [m.id, m.skin, m.slim, m.name, m.id === lead, m.muted || m.deaf].join(',')).join('|') + `|${H}|${col.clientWidth}`;
    if (key === P.lineKey) return;
    P.lineKey = key;
    const cr = col.getBoundingClientRect(), sr = stage.getBoundingClientRect();
    const h2 = Math.round(H * 0.7), w2 = Math.round(h2 * 0.5);
    const cx = sr.left - cr.left + sr.width / 2;
    const floor = cr.bottom - sr.bottom + (H - h2) / 18;   // a model's feet sit 1/18 of its stage above the stage bottom
    // inner pair just clear of you; on a narrow window they tuck in behind your shoulders and the outer pair stands behind the side cards
    const d1 = Math.max(H * 0.32, Math.min(H * 0.44, cr.width / 2 - w2 / 2 + 24)), d2 = d1 + w2 * 0.95, slots = [-d1, d1, -d2, d2];
    const stages = [], tagEls = [];
    lineup.replaceChildren(...others.map((m, i) => {
      const st = h('div', { class: 'pl-stage' });
      st.style.width = w2 + 'px'; st.style.height = h2 + 'px';
      const tag = h('div', { class: 'pl-tag' + (m.speaking ? ' talking' : ''), 'data-pid': m.id },
        m.id === lead ? ico(I.crown, 'pl-crown') : null, h('span', { class: 'pl-name' }, m.name), m.muted || m.deaf ? ico(m.deaf ? I.deafOff : I.micOff, 'pl-mute') : null);
      tag.style.bottom = Math.round(floor + h2 * (1 - 0.056) + 10) + 'px';
      tag.style.left = Math.round(cx + slots[i]) + 'px';
      tagEls.push(tag);
      const wrap = h('div', { class: 'pl-member ' + (i % 2 ? 'r' : 'l') }, h('div', { class: 'pl-floor' }), st);
      wrap.style.left = Math.round(cx + slots[i] - w2 / 2) + 'px';
      wrap.style.bottom = Math.round(floor) + 'px';
      wrap.style.width = w2 + 'px'; wrap.style.height = h2 + 'px';
      wrap.style.animationDelay = i * 60 + 'ms';
      stages.push([st, m]);
      return wrap;
    }));
    tags.replaceChildren(...tagEls);
    for (const [st, m] of stages) OrbitScene.player(st, m.skin || 'steve.png', m.slim, {});
  }
  window.addEventListener('resize', () => { clearTimeout(renderLineup.t); renderLineup.t = setTimeout(renderLineup, 220); });
  document.addEventListener('orbit:tab', e => { if (e.detail === 'play') setTimeout(renderLineup, 60); });

  // ------------------------------------------------------------------ boot
  render();
  let tries = 0;
  const boot = setInterval(() => {   // a reload (Ctrl+R) puts you back in the party you were in
    if (!(S.settings && S.settings.renderer) && ++tries < 60) return;
    clearInterval(boot);
    const saved = JSON.parse(sessionStorage.getItem(LS('cur')) || 'null');
    if (saved && saved.code) enter(saved.code);
    renderLineup();
  }, 250);
  window.orbitParty = P;   // for debugging from the console
})();
