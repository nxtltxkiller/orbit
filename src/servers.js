'use strict';
// Reads the multiplayer list from servers.dat (uncompressed NBT) so the launcher can offer one-click joins.
const fs = require('fs');
const path = require('path');
const P = require('./paths');

function readNbt(buf) {
  let o = 0;
  const u8 = () => buf.readUInt8(o++);
  const i16 = () => { const v = buf.readInt16BE(o); o += 2; return v; };
  const i32 = () => { const v = buf.readInt32BE(o); o += 4; return v; };
  const str = () => { const n = buf.readUInt16BE(o); o += 2; const s = buf.toString('utf8', o, o + n); o += n; return s; };
  const payload = type => {
    switch (type) {
      case 1: return buf.readInt8(o++);
      case 2: return i16();
      case 3: return i32();
      case 4: { const v = buf.readBigInt64BE(o); o += 8; return v; }
      case 5: { const v = buf.readFloatBE(o); o += 4; return v; }
      case 6: { const v = buf.readDoubleBE(o); o += 8; return v; }
      case 7: { const n = i32(); const v = buf.subarray(o, o + n); o += n; return v; }
      case 8: return str();
      case 9: { const t = u8(); const n = i32(); const a = []; for (let i = 0; i < n; i++) a.push(payload(t)); return a; }
      case 10: { const c = {}; for (;;) { const t = u8(); if (t === 0) return c; const k = str(); c[k] = payload(t); } }
      case 11: { const n = i32(); const a = []; for (let i = 0; i < n; i++) a.push(i32()); return a; }
      case 12: { const n = i32(); o += n * 8; return []; }
      default: throw new Error('bad NBT tag ' + type);
    }
  };
  if (u8() !== 10) throw new Error('servers.dat is not an NBT compound');
  str();
  return payload(10);
}

function list() {
  const file = path.join(P.INSTANCE, 'servers.dat');
  if (!fs.existsSync(file)) return [];
  try {
    return (readNbt(fs.readFileSync(file)).servers || [])
      .filter(s => s && s.ip)
      .map(s => ({ name: s.name || s.ip, ip: s.ip, icon: s.icon ? 'data:image/png;base64,' + s.icon : null }));
  } catch { return []; }
}

// ---- Server List Ping: what the multiplayer screen shows (players online, latency), for the Play home
const net = require('net');
const dns = require('dns').promises;
const varint = n => { const b = []; n >>>= 0; do { let x = n & 0x7f; n >>>= 7; if (n) x |= 0x80; b.push(x); } while (n); return Buffer.from(b); };
const packet = (id, ...parts) => { const body = Buffer.concat([varint(id), ...parts]); return Buffer.concat([varint(body.length), body]); };
function readVarint(buf, o) { let v = 0, s = 0, b; do { if (o >= buf.length) return null; b = buf[o++]; v |= (b & 0x7f) << s; s += 7; } while (b & 0x80 && s < 35); return [v >>> 0, o]; }

function splitAddr(ip) {
  const m = /^\[?([^\]]+?)\]?(?::(\d+))?$/.exec(String(ip).trim());
  return { host: m ? m[1] : String(ip), port: m && m[2] ? +m[2] : 0 };
}

async function ping(ip, timeoutMs = 3500) {
  let { host, port } = splitAddr(ip);
  const named = host;   // the handshake carries the name the player typed (proxies like TCPShield route on it)
  if (!port) {   // SRV record (_minecraft._tcp.host), like the game does
    try { const r = await Promise.race([dns.resolveSrv('_minecraft._tcp.' + host), new Promise((_, no) => setTimeout(no, 1500))]); if (r[0]) { host = r[0].name; port = r[0].port; } } catch {}
  }
  port = port || 25565;
  return new Promise(resolve => {
    const sock = net.connect({ host, port });
    let buf = Buffer.alloc(0), status = null, sentAt = 0, done = false;
    const finish = v => { if (done) return; done = true; clearTimeout(timer); sock.destroy(); resolve(v); };
    const timer = setTimeout(() => finish(status ? { ...status, ms: null } : { ip, online: false }), timeoutMs);
    const fail = () => finish(status ? { ...status, ms: null } : { ip, online: false });
    sock.on('error', fail); sock.on('close', fail);
    sock.on('connect', () => {
      const h = Buffer.from(named, 'utf8');
      const portBuf = Buffer.alloc(2); portBuf.writeUInt16BE(port);
      sock.write(packet(0, varint(-1), varint(h.length), h, portBuf, varint(1)));   // handshake -> status
      sock.write(packet(0));                                                        // status request
    });
    sock.on('data', d => {
      buf = Buffer.concat([buf, d]);
      if (buf.length > 1 << 20) return finish({ ip, online: false });   // nobody sends a 1 MB status
      for (;;) {
        const len = readVarint(buf, 0); if (!len || buf.length < len[1] + len[0]) return;
        const frame = buf.subarray(len[1], len[1] + len[0]); buf = buf.subarray(len[1] + len[0]);
        const id = readVarint(frame, 0); if (!id) return;
        if (id[0] === 0 && !status) {
          const sl = readVarint(frame, id[1]); if (!sl) return;
          let j = {}; try { j = JSON.parse(frame.toString('utf8', sl[1], sl[1] + sl[0])); } catch {}
          const motd = typeof j.description === 'string' ? j.description : j.description ? flatten(j.description) : '';
          status = { ip, online: true, players: j.players ? j.players.online | 0 : 0, max: j.players ? j.players.max | 0 : 0, version: j.version ? String(j.version.name || '') : '', motd: motd.replace(/§./g, '').trim().slice(0, 120),
            favicon: typeof j.favicon === 'string' && j.favicon.startsWith('data:image/png;base64,') && j.favicon.length < 65536 ? j.favicon : null };
          const t = Buffer.alloc(8); t.writeBigInt64BE(BigInt(Date.now()));
          sentAt = Date.now(); sock.write(packet(1, t));   // ping -> pong gives the latency
        } else if (id[0] === 1 && status) finish({ ...status, ms: Date.now() - sentAt });
      }
    });
  });
}
const flatten = c => (c.text || '') + (Array.isArray(c.extra) ? c.extra.map(x => typeof x === 'string' ? x : flatten(x)).join('') : '');

async function pingAll(ips) {
  const list = (Array.isArray(ips) ? ips : []).map(String).filter(Boolean).slice(0, 8);
  return Promise.all(list.map(ip => ping(ip).catch(() => ({ ip, online: false }))));
}

module.exports = { list, ping, pingAll };

if (require.main === module) {   // self-check: node src/servers.js [host]
  const assert = require('assert');
  assert.deepEqual(splitAddr('a.b:1234'), { host: 'a.b', port: 1234 }); assert.deepEqual(splitAddr('a.b'), { host: 'a.b', port: 0 });
  assert.equal(readVarint(varint(300), 0)[0], 300);
  assert.equal(flatten({ text: 'a', extra: [{ text: 'b' }, 'c'] }), 'abc');
  if (process.argv[2]) ping(process.argv[2]).then(r => console.log(r)); else console.log('ok');
}
