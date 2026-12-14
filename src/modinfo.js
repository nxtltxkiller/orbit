'use strict';
// Reads fabric.mod.json (and the icon) straight out of a mod jar: a tiny zip
// central-directory reader, because Node has zlib but no zip support.
const fs = require('fs');
const zlib = require('zlib');

/** Every entry name in a jar (central directory only, nothing inflated). */
function entryNames(file) {
  const names = [];
  readEntry(file, null, n => names.push(n));
  return names;
}

function readEntry(file, wanted, onName) {
  const fd = fs.openSync(file, 'r');
  try {
    const size = fs.fstatSync(fd).size;
    const tailLen = Math.min(size, 65557);
    const tail = Buffer.alloc(tailLen);
    fs.readSync(fd, tail, 0, tailLen, size - tailLen);
    let eocd = -1;
    for (let i = tailLen - 22; i >= 0; i--) if (tail.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
    if (eocd < 0) return null;
    const cdSize = tail.readUInt32LE(eocd + 12);
    const cdOff = tail.readUInt32LE(eocd + 16);
    const cd = Buffer.alloc(cdSize);
    fs.readSync(fd, cd, 0, cdSize, cdOff);
    for (let p = 0; p + 46 <= cd.length && cd.readUInt32LE(p) === 0x02014b50;) {
      const method = cd.readUInt16LE(p + 10);
      const csize = cd.readUInt32LE(p + 20);
      const nlen = cd.readUInt16LE(p + 28);
      const xlen = cd.readUInt16LE(p + 30);
      const clen = cd.readUInt16LE(p + 32);
      const loff = cd.readUInt32LE(p + 42);
      const name = cd.toString('utf8', p + 46, p + 46 + nlen);
      if (onName) onName(name);
      if (name === wanted) {
        const lh = Buffer.alloc(30);
        fs.readSync(fd, lh, 0, 30, loff);
        const data = Buffer.alloc(csize);
        fs.readSync(fd, data, 0, csize, loff + 30 + lh.readUInt16LE(26) + lh.readUInt16LE(28));
        if (method === 0) return data;
        if (method === 8) return zlib.inflateRawSync(data);
        return null;
      }
      p += 46 + nlen + xlen + clen;
    }
    return null;
  } finally {
    fs.closeSync(fd);
  }
}

function parseLenient(text) {
  try { return JSON.parse(text); } catch {}
  return JSON.parse(text.replace(/^\s*\/\/.*$/gm, '').replace(/,(\s*[}\]])/g, '$1'));
}

const cache = new Map();

function readModInfo(file) {
  let stat;
  try { stat = fs.statSync(file); } catch { return null; }
  const key = `${file}|${stat.size}|${stat.mtimeMs}`;
  if (cache.has(key)) return cache.get(key);
  let info = null;
  try {
    const buf = readEntry(file, 'fabric.mod.json');
    if (buf) {
      const j = parseLenient(buf.toString('utf8').replace(/^﻿/, ''));
      info = {
        id: j.id,
        name: j.name || j.id,
        version: String(j.version || ''),
        description: typeof j.description === 'string' ? j.description : '',
        iconPath: typeof j.icon === 'string' ? j.icon : (j.icon && Object.values(j.icon).pop()) || null,
        breaks: j.breaks && typeof j.breaks === 'object' ? j.breaks : {}, // { modid: version predicate }
        conflicts: j.conflicts && typeof j.conflicts === 'object' ? j.conflicts : {},
        depends: j.depends && typeof j.depends === 'object' ? Object.keys(j.depends) : [],
        provides: Array.isArray(j.provides) ? j.provides : [],   // OneConfig provides "oneconfigv1", which its add-ons depend on
      };
    }
  } catch { info = null; }
  cache.set(key, info);
  return info;
}

function readIcon(file, iconPath) {
  if (!iconPath) return null;
  try {
    const buf = readEntry(file, iconPath.replace(/^\//, ''));
    return buf ? 'data:image/png;base64,' + buf.toString('base64') : null;
  } catch { return null; }
}

// ---- Vulkan check: does this jar call OpenGL itself? (VulkanMod has no OpenGL; such mods crash or flicker.)
// Looks inside every .class for references to org/lwjgl/opengl/GL*, including jars bundled inside the jar.
const GL = Buffer.from('org/lwjgl/opengl/GL');
function zipEntries(buf, each) {   // calls each(name, () => data) for every entry of a zip held in memory
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  if (eocd < 0) return;
  let p = buf.readUInt32LE(eocd + 16);
  const end = p + buf.readUInt32LE(eocd + 12);
  while (p + 46 <= end && buf.readUInt32LE(p) === 0x02014b50) {
    const method = buf.readUInt16LE(p + 10), csize = buf.readUInt32LE(p + 20), nlen = buf.readUInt16LE(p + 28), xlen = buf.readUInt16LE(p + 30), clen = buf.readUInt16LE(p + 32), loff = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nlen);
    const data = () => {
      const start = loff + 30 + buf.readUInt16LE(loff + 26) + buf.readUInt16LE(loff + 28), raw = buf.subarray(start, start + csize);
      return method === 0 ? raw : method === 8 ? zlib.inflateRawSync(raw) : Buffer.alloc(0);
    };
    if (each(name, data) === true) return true;
    p += 46 + nlen + xlen + clen;
  }
}
function bufUsesGL(buf, depth = 0) {
  return zipEntries(buf, (name, data) => {
    try {
      if (name.endsWith('.class')) return data().includes(GL) || undefined;
      if (depth < 2 && name.endsWith('.jar')) return bufUsesGL(data(), depth + 1) || undefined;
    } catch {}
  }) === true;
}
const glCache = new Map();
function usesOpenGL(file) {
  let stat; try { stat = fs.statSync(file); } catch { return false; }
  const key = `${stat.size}|${stat.mtimeMs}|${file.replace(/\.disabled$/i, '')}`;
  if (!glCache.has(key)) { let r = false; try { r = bufUsesGL(fs.readFileSync(file)); } catch {} glCache.set(key, r); }
  return glCache.get(key);
}

module.exports = { readModInfo, readIcon, readEntry, entryNames, usesOpenGL, zipEntries };
