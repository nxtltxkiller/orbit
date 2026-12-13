'use strict';
// Microsoft -> Xbox Live -> XSTS -> Minecraft sign-in. The player types their
// password into Microsoft's own page; Orbit only ever sees the resulting tokens.
// Requests go through Electron's net (Chromium's stack), which trusts the
// Windows certificate store, so Norton's HTTPS scanning doesn't break them.
const { BrowserWindow, net, session } = require('electron');

const CLIENT_ID = '00000000402b5328'; // the official Minecraft launcher's Microsoft app
const REDIRECT = 'https://login.live.com/oauth20_desktop.srf';
const SCOPE = 'service::user.auth.xboxlive.com::MBI_SSL';

class AuthError extends Error {}

async function http(url, { method = 'GET', json, form, bearer } = {}) {
  const headers = { Accept: 'application/json' };
  let body;
  if (json) { headers['Content-Type'] = 'application/json'; body = JSON.stringify(json); }
  if (form) { headers['Content-Type'] = 'application/x-www-form-urlencoded'; body = new URLSearchParams(form).toString(); }
  if (bearer) headers.Authorization = `Bearer ${bearer}`;
  const res = await net.fetch(url, { method, headers, body });
  const text = await res.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch {}
  return { status: res.status, ok: res.ok, data };
}

function askMicrosoft(parent) {
  if (require('electron').hosted) {   // Edge-hosted launcher (src/host): Microsoft's page in a throwaway Edge window
    const url = 'https://login.live.com/oauth20_authorize.srf?' + new URLSearchParams({ client_id: CLIENT_ID, response_type: 'code', scope: SCOPE, redirect_uri: REDIRECT, prompt: 'select_account' });
    return require('./host/login').ask(url, REDIRECT).then(hit => {
      const q = new URL(hit).searchParams;
      if (q.get('code')) return q.get('code');
      throw new AuthError(q.get('error_description') || q.get('error') || 'Sign-in was cancelled.');
    }, e => { throw new AuthError(e.message); });
  }
  return new Promise((resolve, reject) => {
    const ses = session.fromPartition('orbit-login'); // in-memory: no Microsoft cookies kept
    const w = new BrowserWindow({
      width: 520, height: 720, parent, modal: !!parent, title: 'Sign in with Microsoft',
      autoHideMenuBar: true, backgroundColor: '#ffffff',
      webPreferences: { session: ses, contextIsolation: true, nodeIntegration: false, sandbox: true },
    });
    let done = false;
    const finish = (err, code) => {
      if (done) return;
      done = true;
      if (!w.isDestroyed()) w.destroy();
      ses.clearStorageData().catch(() => {});
      if (err) reject(err); else resolve(code);
    };
    const check = url => {
      if (!url || !url.startsWith(REDIRECT)) return false;
      const q = new URL(url).searchParams;
      if (q.get('code')) finish(null, q.get('code'));
      else finish(new AuthError(q.get('error_description') || q.get('error') || 'Sign-in was cancelled.'));
      return true;
    };
    w.webContents.on('will-redirect', (e, url) => { if (check(url)) e.preventDefault(); });
    w.webContents.on('will-navigate', (e, url) => { if (check(url)) e.preventDefault(); });
    w.webContents.on('did-navigate', (e, url) => check(url));
    w.on('closed', () => finish(new AuthError('Sign-in window was closed.')));
    const url = 'https://login.live.com/oauth20_authorize.srf?' + new URLSearchParams({
      client_id: CLIENT_ID, response_type: 'code', scope: SCOPE, redirect_uri: REDIRECT, prompt: 'select_account',
    });
    w.loadURL(url).catch(() => {}); // rejects with ERR_ABORTED once the final redirect is caught
  });
}

async function msaToken(params) {
  const r = await http('https://login.live.com/oauth20_token.srf', {
    method: 'POST',
    form: { client_id: CLIENT_ID, redirect_uri: REDIRECT, scope: SCOPE, ...params },
  });
  if (!r.ok || !r.data?.access_token) {
    throw new AuthError('Microsoft sign-in failed: ' + (r.data?.error_description || `HTTP ${r.status}`));
  }
  return r.data;
}

async function xboxUserToken(msaAccess) {
  // Live tokens take the "t=" ticket prefix; the others are fallbacks for other token kinds.
  for (const prefix of ['t=', 'd=', '']) {
    const r = await http('https://user.auth.xboxlive.com/user/authenticate', {
      method: 'POST',
      json: {
        Properties: { AuthMethod: 'RPS', SiteName: 'user.auth.xboxlive.com', RpsTicket: prefix + msaAccess },
        RelyingParty: 'http://auth.xboxlive.com',
        TokenType: 'JWT',
      },
    });
    if (r.ok && r.data?.Token) return r.data.Token;
  }
  throw new AuthError('Xbox Live rejected the Microsoft sign-in.');
}

const XSTS_REASONS = {
  2148916233: 'This Microsoft account has no Xbox profile yet. Sign in once at minecraft.net, then try again.',
  2148916235: 'Xbox Live is not available in your country.',
  2148916236: 'This account needs adult verification before it can play.',
  2148916237: 'This account needs adult verification before it can play.',
  2148916238: 'This is a child account: an adult has to add it to a Microsoft Family first.',
};

async function xsts(userToken, relyingParty) {
  const r = await http('https://xsts.auth.xboxlive.com/xsts/authorize', {
    method: 'POST',
    json: { Properties: { SandboxId: 'RETAIL', UserTokens: [userToken] }, RelyingParty: relyingParty, TokenType: 'JWT' },
  });
  if (r.ok && r.data?.Token) {
    const claims = r.data.DisplayClaims.xui[0];
    return { token: r.data.Token, uhs: claims.uhs, xid: claims.xid };
  }
  const code = r.data?.XErr;
  throw new AuthError(XSTS_REASONS[code] || `Xbox authorization failed (${code || 'HTTP ' + r.status}).`);
}

async function minecraftToken(uhs, xstsToken) {
  const r = await http('https://api.minecraftservices.com/authentication/login_with_xbox', {
    method: 'POST',
    json: { identityToken: `XBL3.0 x=${uhs};${xstsToken}` },
  });
  if (!r.ok || !r.data?.access_token) throw new AuthError(`Minecraft sign-in failed (HTTP ${r.status}).`);
  return { token: r.data.access_token, expiresAt: Date.now() + (r.data.expires_in || 86400) * 1000 };
}

async function minecraftProfile(mcToken) {
  const r = await http('https://api.minecraftservices.com/minecraft/profile', { bearer: mcToken });
  if (r.status === 404) throw new AuthError('This account does not own Minecraft: Java Edition.');
  if (!r.ok || !r.data?.id) throw new AuthError(`Could not load your Minecraft profile (HTTP ${r.status}).`);
  const skin = (r.data.skins || []).find(s => s.state === 'ACTIVE') || (r.data.skins || [])[0];
  return {
    id: r.data.id,
    name: r.data.name,
    skinUrl: skin?.url ? skin.url.replace(/^http:/, 'https:') : null,
    slim: skin?.variant === 'SLIM',
  };
}

async function fromMsa(msa) {
  const userToken = await xboxUserToken(msa.access_token);
  const mcXsts = await xsts(userToken, 'rp://api.minecraftservices.com/');
  const mc = await minecraftToken(mcXsts.uhs, mcXsts.token);
  const profile = await minecraftProfile(mc.token);
  let xuid = '0';
  try { xuid = (await xsts(userToken, 'http://xboxlive.com')).xid || '0'; } catch {}
  return { msaRefresh: msa.refresh_token, mc, profile, xuid };
}

async function login(parent) {
  const code = await askMicrosoft(parent);
  return fromMsa(await msaToken({ grant_type: 'authorization_code', code }));
}

/** Returns the account with a Minecraft token valid for at least 10 more minutes. */
async function ensureFresh(account) {
  if (account.mc && account.mc.expiresAt - Date.now() > 10 * 60 * 1000) return account;
  if (!account.msaRefresh) throw new AuthError('Your session expired. Sign in again.');
  return fromMsa(await msaToken({ grant_type: 'refresh_token', refresh_token: account.msaRefresh }));
}

module.exports = { login, ensureFresh, minecraftProfile, AuthError };
