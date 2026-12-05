'use strict';
// AI page: train the PvP bot, watch it fight, feed it videos. Status comes from the trainer
// (status.json via ai:status) every 2 s while this page is open or training runs.
(() => {
  const RANKS = [[0, 'Clueless'], [15, 'Finding its feet'], [30, 'Learning to aim'], [45, 'Landing hits'], [60, 'Winning fights'], [75, 'Dangerous'], [90, 'Sweat']];
  let timer = null, last = null;
  const pct = v => Math.max(0, Math.min(100, v));
  const fmt = n => (n >= 1e6 ? (n / 1e6).toFixed(2) + 'M' : n >= 1e3 ? (n / 1e3).toFixed(1) + 'K' : String(n));
  const time = s => (s >= 3600 ? `${Math.floor(s / 3600)}h ${Math.floor(s % 3600 / 60)}m` : `${Math.floor(s / 60)}m`);

  function render(s) {
    last = s;
    const u = pct(s.understanding || 0), p = pct((s.steps || 0) / (s.target || 2e6) * 100);
    $('aiU').textContent = Math.round(u) + '%';
    $('aiUBar').style.width = u + '%';
    $('aiRank').textContent = RANKS.filter(r => u >= r[0]).pop()[1];
    $('aiP').textContent = (p < 10 ? p.toFixed(1) : Math.round(p)) + '%';
    $('aiPBar').style.width = p + '%';
    $('aiSteps').textContent = `${fmt(s.steps || 0)} steps · brain v${s.version || 0}`;

    const tile = (v, label) => h('div', { class: 'ai-stat' }, h('b', {}, v), h('span', {}, label));
    $('aiStats').replaceChildren(
      tile(fmt(s.fights || 0), 'fights fought'),
      tile(Math.round((s.winRate || 0) * 100) + '%', 'wins, last 100 fights'),
      tile(Math.round((s.accuracy || 0) * 100) + '%', 'swings that land'),
      tile(Math.round((s.critRate || 0) * 100) + '%', 'hits that are crits'),
      tile((s.avgHits || 0).toFixed(1), 'hits landed per fight'),
      tile((s.avgHitsTaken || 0).toFixed(1), 'hits taken per fight'),
      tile((s.avgReach || 0).toFixed(2), 'blocks, average hit reach (3.00 max)'),
      tile(time(s.uptimeSec || 0), 'trained this session'));

    const training = s.trainerRunning;
    $('aiTrain').classList.toggle('running', training);
    $('aiTrainText').textContent = training ? 'TRAINING' : 'START TRAINING';
    $('aiTrainSub').textContent = !training ? 'Then press F8 in your practice world'
      : s.fights ? `Learning · brain v${s.version || 0}` : 'Ready: press F8 next to your PvP bot';
    $('aiStop').classList.toggle('hidden', !training);
    $('aiNote').textContent = !s.python ? 'Training needs Python with PyTorch on this PC.' : '';

    const vid = s.video || {};
    $('aiVidBrain').textContent = vid.readerVersion
      ? `Video reader v${vid.readerVersion}: reads moves ${Math.round(vid.readerAccuracy * 100)}% right on fights it hasn't seen · practised on ${vid.practiceMinutes} min of his fights · watched ${vid.watchedMinutes} min of video`
      : 'His video reader starts practising after a few minutes of his fights (training on, F8 in your world).';
    // Report card: the theory exam (copying the pros on videos it never studied, next to what guessing the most common
    // key scores) and the practical one (20 rounds, best moves only: wins, hits, every technique's success rate).
    const ex = s.exam, share = v => v == null ? '–' : Math.round(v * 100) + '%';   // (pct is the page's clamp)
    $('aiExamCard').classList.toggle('hidden', !ex && !s.examRunning);
    if (ex || s.examRunning) {
      // The bar's fill is set through element.style: the page's content security policy drops style attributes.
      const bar = v => { const i = h('i'); i.style.background = `linear-gradient(90deg, var(--green) ${(v || 0) * 100}%, rgba(255, 255, 255, .1) ${(v || 0) * 100}%)`; return i; };
      const row = (label, v, note) => h('div', { class: 'ai-exam-row' + (v == null ? ' none' : '') },
        h('span', {}, label), bar(v), h('b', {}, share(v)), note ? h('small', {}, note) : null);
      const t = (ex && ex.theory) || {}, p = ex && ex.practical;
      $('aiExamTheory').replaceChildren(...['forward/back', 'strafe', 'jump', 'sprint'].filter(k => t[k])
        .map(k => row(k, t[k].score, `guessing the most common key: ${share(t[k].guessing)}`)), ...(t.overall != null ? [row('overall', t.overall)] : []));
      $('aiExamTheorySub').textContent = t.moves ? `${t.moves.toLocaleString()} moves from videos he never studied` : 'Not taken yet';
      $('aiExamPracSub').textContent = p ? `${p.rounds} rounds, best moves only · won ${p.wins}/${p.rounds} · ${p.hitsPerRound} hits a round`
        : 'Running now: 20 rounds, best moves only…';
      $('aiExamPractical').replaceChildren(...(p ? [['hit trade', p.trade], ['mace smashes', p.smashes], ['stun slams', p.stunSlams],
        ['pearl catches', p.pearlCatches], ['lunges', p.lunges], ['webs', p.webs], ['crits', p.crits]] : []).map(([l, v]) => row(l, v)));
    }
    const vids = s.videos || [];
    $('aiVidSum').textContent = vids.length ? `${vids.length} video${vids.length > 1 ? 's' : ''} · ${s.videoMinutes} min ready` : s.ffmpeg ? 'No videos yet' : 'Needs ffmpeg to read videos';
    $('aiVideos').replaceChildren(...vids.map(v => h('div', { class: 'ai-video' },
      h('b', {}, v.name), h('span', { class: v.ready ? '' : 'working' }, v.ready ? (v.watched ? `watched · ${v.minutes} min` : `${v.minutes} min · waiting to be watched`) : v.progress || (v.working ? 'Reading frames...' : 'Waiting')))));
  }

  async function refresh() { const s = await api.aiStatus().catch(() => null); if (s) render(s); return s; }
  function poll(on) {
    clearInterval(timer);
    timer = on ? setInterval(async () => {
      const s = await refresh();
      if (s && document.body.dataset.tab !== 'ai' && !s.trainerRunning) poll(false);   // nothing to watch any more
    }, 2000) : null;
  }

  $('aiTrain').addEventListener('click', () => guard(async () => {
    if (last && last.trainerRunning) return;
    await api.aiStart();
    toast('Training is on. Open a singleplayer world with a PvP bot and press F8 next to it.', 'good');
    refresh(); poll(true);
  }));
  $('aiStop').addEventListener('click', () => guard(async () => { await api.aiStop(); toast('Training stopped. Everything it learned is saved.'); setTimeout(refresh, 1500); }));
  $('aiAddVideos').addEventListener('click', () => guard(async () => { await api.aiAddVideos(); refresh(); poll(true); }));
  $('aiLinks').addEventListener('submit', e => {
    e.preventDefault();
    const input = $('aiLinkInput');
    guard(async () => { await api.aiAddLinks(input.value); input.value = ''; toast('Downloading. Each video shows up below when it is ready.', 'good'); refresh(); poll(true); });
  });
  document.addEventListener('orbit:tab', e => { if (e.detail === 'ai') { refresh(); poll(true); } });
})();
