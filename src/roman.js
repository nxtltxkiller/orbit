'use strict';
// Indic lyrics into Roman letters the way people text them ("tere naal main baitha"), so lyrics read in Roman English.
// Devanagari (Hindi), Gurmukhi (Punjabi), Bengali and Gujarati share one layout (offsets from each block's start),
// so one table covers them. Inherent "a" is dropped at word ends and in the middle where Hindi drops it (karna, not karana).
const BLOCKS = [0x0900, 0x0980, 0x0A00, 0x0A80];
const CONS = { 0x15: 'k', 0x16: 'kh', 0x17: 'g', 0x18: 'gh', 0x19: 'n', 0x1A: 'ch', 0x1B: 'chh', 0x1C: 'j', 0x1D: 'jh', 0x1E: 'ny',
  0x1F: 't', 0x20: 'th', 0x21: 'd', 0x22: 'dh', 0x23: 'n', 0x24: 't', 0x25: 'th', 0x26: 'd', 0x27: 'dh', 0x28: 'n', 0x29: 'n',
  0x2A: 'p', 0x2B: 'ph', 0x2C: 'b', 0x2D: 'bh', 0x2E: 'm', 0x2F: 'y', 0x30: 'r', 0x31: 'r', 0x32: 'l', 0x33: 'l', 0x34: 'l',
  0x35: 'v', 0x36: 'sh', 0x37: 'sh', 0x38: 's', 0x39: 'h', 0x58: 'q', 0x59: 'kh', 0x5A: 'gh', 0x5B: 'z', 0x5C: 'r', 0x5D: 'rh', 0x5E: 'f', 0x5F: 'y' };
const NUKTA = { k: 'q', j: 'z', ph: 'f', d: 'r', dh: 'rh', g: 'g', kh: 'kh' };
const VOWEL = { 0x05: 'a', 0x06: 'aa', 0x07: 'i', 0x08: 'ee', 0x09: 'u', 0x0A: 'oo', 0x0B: 'ri', 0x0C: 'li', 0x0D: 'e', 0x0E: 'e', 0x0F: 'e',
  0x10: 'ai', 0x11: 'o', 0x12: 'o', 0x13: 'o', 0x14: 'au' };
const MATRA = { 0x3E: 'aa', 0x3F: 'i', 0x40: 'ee', 0x41: 'u', 0x42: 'oo', 0x43: 'ri', 0x44: 'ri', 0x45: 'e', 0x46: 'e', 0x47: 'e',
  0x48: 'ai', 0x49: 'o', 0x4A: 'o', 0x4B: 'o', 0x4C: 'au' };
const NASAL = new Set([0x01, 0x02, 0x70]);   // chandrabindu, anusvara / bindi, tippi

function off(ch) { const c = ch.codePointAt(0); for (const b of BLOCKS) if (c >= b && c < b + 0x80) return c - b; return -1; }
const INDIC = /[ऀ-૿]/;

/** One word: syllables { c: consonant, v: vowel, inh: true when the vowel is the inherent "a" }, then Roman. */
function word(w) {
  const syl = [];
  let double = false;
  for (let i = 0; i < w.length; i++) {
    const o = off(w[i]);
    if (o < 0) { syl.push({ raw: w[i] }); continue; }
    if (CONS[o]) {
      let c = CONS[o];
      if (off(w[i + 1] || '') === 0x3C) { c = NUKTA[c] || c; i++; }
      if (double) { c = c[0] + c; double = false; }
      syl.push({ c, v: 'a', inh: true });
      continue;
    }
    const last = syl[syl.length - 1];
    if (o === 0x4D) { if (last && last.c) { last.v = ''; last.inh = false; } continue; }   // virama: no vowel
    if (MATRA[o]) { if (last && last.c) { last.v = MATRA[o]; last.inh = false; } continue; }
    if (VOWEL[o]) { syl.push({ c: '', v: VOWEL[o], inh: false }); continue; }
    if (NASAL.has(o)) { if (last) last.n = true; continue; }
    if (o === 0x71) { double = true; continue; }   // Gurmukhi addak: doubles the next consonant
    if (o === 0x03) { syl.push({ raw: 'h' }); continue; }
    if (o === 0x64 || o === 0x65) { syl.push({ raw: '.' }); continue; }
    if (o >= 0x66 && o <= 0x6F) { syl.push({ raw: String(o - 0x66) }); continue; }
  }
  const cs = syl.filter(s => s.c !== undefined);
  // schwa deletion: the last one goes (unless the word is a single letter), and a middle one between two voiced syllables
  if (cs.length > 1 && cs[cs.length - 1].inh) cs[cs.length - 1].v = '';
  for (let i = 1; i < cs.length - 1; i++) {
    const p = cs[i - 1], s = cs[i], n = cs[i + 1];
    if (s.inh && s.c && p.v && !p.dropped && n.c && n.v) { s.v = ''; s.dropped = true; }
  }
  let out = '';
  syl.forEach((s, i) => {
    if (s.raw !== undefined) { out += s.raw; return; }
    let v = s.v;
    const end = !syl.slice(i + 1).some(t => t.c !== undefined);
    if (end && v === 'ee') v = 'i';      // texting style: "teri", not "teree"
    if (end && v === 'oo') v = 'u';      // "tu", "hu"
    if (end && v === 'aa' && !s.n) v = 'a';   // "karna", "baitha" (but "haan")
    out += s.c + v + (s.n ? 'n' : '');
  });
  return out;
}
/** A whole line: only words with Indic letters change. */
function roman(line) {
  if (!INDIC.test(line)) return line;
  return line.replace(/[ऀ-૿]+/g, w => word(w)).replace(/\s+/g, ' ').trim();
}
module.exports = { roman, INDIC };

if (require.main === module) {   // node src/roman.js: self-check
  const assert = require('assert');
  assert.equal(roman('तेरे'), 'tere');
  assert.equal(roman('मैं'), 'main');
  assert.equal(roman('करना'), 'karna');
  assert.equal(roman('हाँ'), 'haan');
  assert.equal(roman('तू'), 'tu');
  assert.equal(roman('समझ'), 'samajh');
  assert.equal(roman('ਤੇਰੇ'), 'tere');
  assert.equal(roman('hello दिल'), 'hello dil');
  console.log(roman('सच्ची तू या मैं झूठा, हुन की करना, हाँ हाँ'));
  console.log(roman('तेरे नाली में बैठा, हुन की करना, हाँ हाँ'));
  console.log('roman self-check ok');
}
