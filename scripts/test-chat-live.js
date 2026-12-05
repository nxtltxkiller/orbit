'use strict';
// Live check of Orbit Chat over the real relay (ntfy.sh), with two throwaway identities in temp folders:
// they add each other by friend code, Alice sends Bob a message, Bob's Orbit must receive and decrypt it.
// Run: node scripts/test-chat-live.js
const { execFileSync, spawn } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

if (process.argv[2] === 'child') {
  const chat = require('../src/chat');
  const [, , , cmd, name, a, b] = process.argv;
  const got = [];
  chat.start({ name, uuid: '' }, (ch, data) => { if (ch === 'chat:message') { process.stdout.write('GOT ' + data.msg.text + '\n'); process.exit(0); } });
  (async () => {
    if (cmd === 'code') { process.stdout.write(chat.publicState().me.code); process.exit(0); }
    if (cmd === 'add') { await chat.addFriend(a); process.exit(0); }
    if (cmd === 'send') { await chat.addFriend(a); await chat.send('dm:' + chat.decodeCode(a).pub, b); process.stdout.write('SENT\n'); setTimeout(() => process.exit(0), 500); }
    if (cmd === 'listen') { await chat.addFriend(a); setTimeout(() => { process.stdout.write('TIMEOUT\n'); process.exit(1); }, 25000); }
  })().catch(e => { process.stdout.write('ERR ' + e.message + '\n'); process.exit(2); });
  return;
}

const home = n => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-live-' + n + '-')); fs.mkdirSync(path.join(d, '.orbit')); return d; };
const env = dir => ({ ...process.env, HOME: dir, USERPROFILE: dir });
const A = home('a'), B = home('b');
const codeA = execFileSync(process.execPath, [__filename, 'child', 'code', 'Alice'], { env: env(A), encoding: 'utf8' });
const codeB = execFileSync(process.execPath, [__filename, 'child', 'code', 'Bob'], { env: env(B), encoding: 'utf8' });
const bob = spawn(process.execPath, [__filename, 'child', 'listen', 'Bob', codeA], { env: env(B) });
let out = '';
bob.stdout.on('data', d => { out += d; });
bob.on('exit', code => {
  console.log(out.trim());
  for (const d of [A, B]) fs.rmSync(d, { recursive: true, force: true });
  console.log(/GOT hello from alice/.test(out) ? 'ok' : 'FAILED');
  process.exit(/GOT hello from alice/.test(out) ? 0 : 1);
});
setTimeout(() => console.log(execFileSync(process.execPath, [__filename, 'child', 'send', 'Alice', codeB, 'hello from alice'], { env: env(A), encoding: 'utf8' }).trim()), 4000);
