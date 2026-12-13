// Browser side of the Edge-hosted launcher (src/host/shim.js serves it before src/preload.js): a require('electron')
// whose ipcRenderer talks to the local Node host over fetch + Server-Sent Events, so preload.js builds
// window.orbit unchanged. Not loaded in the Electron build.
(() => {
  'use strict';
  const m = /[#&]t=([\w-]+)/.exec(location.hash);
  if (m) { sessionStorage.setItem('orbit-token', m[1]); history.replaceState(null, '', location.pathname); }
  const token = sessionStorage.getItem('orbit-token') || '';
  const post = body => fetch('/ipc', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-Orbit': token }, body: JSON.stringify(body) });

  const listeners = new Map();
  const ipcRenderer = {
    async invoke(ch, ...args) {
      const r = await post({ kind: 'invoke', ch, args });
      if (!r.ok) throw new Error(`Error invoking remote method '${ch}': host said ${r.status}`);
      const j = await r.json();
      if (j.error) throw new Error(j.error);
      return j.value;
    },
    send(ch, ...args) { post({ kind: 'send', ch, args }).catch(() => {}); },
    on(ch, fn) { if (!listeners.has(ch)) listeners.set(ch, []); listeners.get(ch).push(fn); return ipcRenderer; },
    removeAllListeners(ch) { listeners.delete(ch); },
  };
  const es = new EventSource('/events?t=' + encodeURIComponent(token));
  es.onmessage = e => {
    let msg; try { msg = JSON.parse(e.data); } catch { return; }
    for (const fn of listeners.get(msg.channel) || []) { try { fn({}, msg.data); } catch (err) { console.error(err); } }
  };

  const report = text => post({ kind: 'log', text }).catch(() => {});
  addEventListener('error', e => report(`${e.message} (${e.filename}:${e.lineno})`));
  addEventListener('unhandledrejection', e => report('unhandled: ' + (e.reason && e.reason.stack || e.reason)));
  // a dropped file would navigate away from the launcher, like Electron's will-navigate guard
  addEventListener('dragover', e => e.preventDefault());
  addEventListener('drop', e => { if (!e.defaultPrevented) e.preventDefault(); });

  window.require = name => {
    if (name !== 'electron') throw new Error('Cannot find module ' + name);
    return { ipcRenderer, contextBridge: { exposeInMainWorld: (key, api) => { window[key] = api; } } };
  };
})();
