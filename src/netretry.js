'use strict';
// Every main-process fetch goes through here: a dropped connection (Node's bare "TypeError: fetch failed", e.g. the
// ntfy.sh relay resetting once) is retried twice for requests without a body, and the last failure becomes a
// message a player can read ("Couldn't reach ntfy.sh ...") instead of the raw error. HTTP error statuses and
// aborts/timeouts pass through untouched: those are answers, not dropped connections.
const wait = ms => new Promise(r => setTimeout(r, ms));

function host(url) {
  try { return new URL(String(url && url.url || url)).host; } catch { return 'the server'; }
}

function withRetry(raw, delays = [400, 1200]) {
  const f = async (url, opts = {}) => {
    for (let i = 0; ; i++) {
      try {
        return await raw(url, opts);
      } catch (e) {
        if (!(e && e.name === 'TypeError') || (opts.signal && opts.signal.aborted)) throw e;
        if (!opts.body && i < delays.length) { await wait(delays[i]); continue; }
        const err = new Error(`Couldn't reach ${host(url)}. Check your internet and try again.`);
        err.cause = e;
        throw err;
      }
    }
  };
  f.orbitRetry = true;
  return f;
}

if (globalThis.fetch && !globalThis.fetch.orbitRetry) globalThis.fetch = withRetry(globalThis.fetch);
module.exports = { withRetry, host };

if (require.main === module) {
  // self-check: node src/netretry.js
  const assert = require('assert');
  (async () => {
    let n = 0;
    const flaky = withRetry(async () => { if (++n < 3) throw new TypeError('fetch failed'); return 'ok'; }, [0, 0]);
    const dead = withRetry(async () => { throw new TypeError('fetch failed'); }, [0, 0]);
    let posts = 0;
    const deadPost = withRetry(async () => { posts++; throw new TypeError('fetch failed'); }, [0, 0]);
    const slow = withRetry(async () => { const e = new Error('timed out'); e.name = 'TimeoutError'; throw e; }, [0, 0]);
    assert.strictEqual(await flaky('https://ntfy.sh/x'), 'ok');
    await assert.rejects(dead('https://ntfy.sh/x'), /Couldn't reach ntfy\.sh\./);
    await assert.rejects(deadPost('https://ntfy.sh/x', { method: 'POST', body: 'a' }), /Couldn't reach/);
    assert.strictEqual(posts, 1);   // a POST is never sent twice
    await assert.rejects(slow('https://ntfy.sh/x'), /timed out/);
    console.log('netretry ok');
  })().catch(e => { console.error(e); process.exit(1); });
}
