'use strict';
// Self-check for src/chat.js without the network: two Orbit identities (in temp folders) exchange friend codes,
// each seals a message for the other, the other opens it, and a third identity cannot.
// Run: node scripts/test-chat.js
const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');
const assert = require('assert');

if (process.argv[2] === 'child') {   // runs as one identity: HOME/USERPROFILE point at its own folder
  const chat = require('../src/chat');
  const [, , , cmd, a, b] = process.argv;
  chat.start({ name: cmd === 'code' ? a : 'x', uuid: '0' }, () => {});
  const out = cmd === 'code' ? chat.publicState().me.code
    : cmd === 'seal' ? chat._seal(chat._pairKey(chat.decodeCode(a).pub), { t: 'msg', text: b })
    : JSON.stringify(chat._open(chat._pairKey(chat.decodeCode(a).pub), b));
  process.stdout.write(out);
  process.exit(0);
}

const home = n => { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'orbit-chat-' + n + '-')); fs.mkdirSync(path.join(d, '.orbit')); return d; };
const run = (dir, ...args) => execFileSync(process.execPath, [__filename, 'child', ...args], { env: { ...process.env, HOME: dir, USERPROFILE: dir }, encoding: 'utf8' });
const A = home('a'), B = home('b'), C = home('c');
const codeA = run(A, 'code', 'Alice'), codeB = run(B, 'code', 'Bob'), codeC = run(C, 'code', 'Carl');
assert.ok(codeA.startsWith('ORBIT-FRIEND-') && codeA !== codeB);
const sealed = run(B, 'seal', codeA, 'hi alice');                  // Bob seals for Alice
assert.strictEqual(JSON.parse(run(A, 'open', codeB, sealed)).text, 'hi alice');   // Alice opens it
assert.throws(() => run(C, 'open', codeB, sealed), 'Carl cannot open it');
const back = run(A, 'seal', codeB, 'hey bob');
assert.strictEqual(JSON.parse(run(B, 'open', codeA, back)).text, 'hey bob');
for (const d of [A, B, C]) fs.rmSync(d, { recursive: true, force: true });
console.log('ok');
