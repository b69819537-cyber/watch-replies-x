// Builds the installable watch package: dist/watch-replies-x.wp2app
//
//   node tools/pack_app.mjs
//
// Steps (the same ones as the SDK's scripts/build-app + `wp2apps pack`, without Python):
//   1. cargo build --release (thumbv7em-none-eabi, .cargo/config.toml)
//   2. llvm-objcopy -O binary --set-section-flags .data=alloc,load,contents  -> build/watch-replies.bin
//   3. read the ELF: entry, WP2_ABI_MINOR, R_ARM_ABS32 relocations (the loader needs them to relocate)
//   4. write the WP2A package: 64-byte header + image + relocation table, CRC32 checked
//
// Package format: cmf-watch-sdk src/wp2apps/package.py (HEADER "<4sHBB24sIIIIII8s").
import { execFileSync, spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const NAME = process.env.APP_NAME || 'watch-replies-x';
const VERSION = Number(process.env.APP_VERSION || 5);
const ELF = join(root, 'target', 'thumbv7em-none-eabi', 'release', 'watch-replies-x');
const BIN = join(root, 'build', 'watch-replies-x.bin');
const OUT = join(root, 'dist', `${NAME}.wp2app`);

// ---- CRC32 (IEEE, as zlib.crc32) ----
const CRC_TABLE = new Uint32Array(256);
for (let n = 0; n < 256; n++) {
  let c = n;
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  CRC_TABLE[n] = c >>> 0;
}
function crc32(bytes) {
  let c = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) c = CRC_TABLE[(c ^ bytes[i]) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

// ---- 1. build ----
// Use this app's own icon. The workspace root .cargo/config.toml sets WP2_ICON to the root app's icon;
// an explicit environment variable wins over [env] in that config.
const cargo = process.env.CARGO || 'cargo';
const build = spawnSync(cargo, ['build', '--release'], {
  cwd: root,
  stdio: 'inherit',
  env: { ...process.env, WP2_ICON: join(root, 'assets', 'icon.wp2icon') },
});
if (build.status !== 0) {
  console.error('cargo build failed');
  process.exit(1);
}
if (!existsSync(ELF)) {
  console.error(`missing ${ELF}`);
  process.exit(1);
}

// ---- 2. ELF -> raw image ----
function findObjcopy() {
  if (process.env.LLVM_OBJCOPY) return process.env.LLVM_OBJCOPY;
  const sysroot = execFileSync('rustc', ['--print', 'sysroot'], { encoding: 'utf8' }).trim();
  const lib = join(sysroot, 'lib', 'rustlib');
  for (const dir of readdirSync(lib)) {
    for (const exe of process.platform === 'win32' ? ['llvm-objcopy.exe', 'rust-objcopy.exe'] : ['llvm-objcopy', 'rust-objcopy']) {
      const p = join(lib, dir, 'bin', exe);
      if (existsSync(p)) return p;
    }
  }
  return 'llvm-objcopy';
}
const objcopy = findObjcopy();
mkdirSync(dirname(BIN), { recursive: true });
execFileSync(objcopy, ['-O', 'binary', '--set-section-flags', '.data=alloc,load,contents', ELF, BIN], { stdio: 'inherit' });
const image = readFileSync(BIN);

// ---- 3. ELF facts ----
const elf = readFileSync(ELF);
if (elf.readUInt32BE(0) !== 0x7f454c46) throw new Error('not an ELF file');
const shoff = elf.readUInt32LE(0x20);
const shentsize = elf.readUInt16LE(0x2e);
const shnum = elf.readUInt16LE(0x30);
const sections = [];
for (let i = 0; i < shnum; i++) {
  const at = shoff + i * shentsize;
  sections.push({
    type: elf.readUInt32LE(at + 4),
    flags: elf.readUInt32LE(at + 8),
    addr: elf.readUInt32LE(at + 12),
    off: elf.readUInt32LE(at + 16),
    size: elf.readUInt32LE(at + 20),
    link: elf.readUInt32LE(at + 24),
    info: elf.readUInt32LE(at + 28),
    entsize: elf.readUInt32LE(at + 36),
  });
}
// r_offset as u32: read with readUInt32LE
const relocs = [];
for (const s of sections) {
  if (s.type !== 9 || (sections[s.info].flags & 2) === 0) continue; // SHT_REL of an allocated section
  const symtab = sections[s.link].off;
  for (let at = s.off; at < s.off + s.size; at += 8) {
    const rOffset = elf.readUInt32LE(at);
    const rInfo = elf.readUInt32LE(at + 4);
    const type = rInfo & 0xff;
    const sym = rInfo >>> 8;
    if (type !== 2 && ![0, 3, 10, 11, 30, 42, 51, 53, 54, 102, 103].includes(type)) {
      throw new Error(`unsupported relocation type ${type} at ${rOffset.toString(16)}`);
    }
    const shndx = elf.readUInt16LE(symtab + 16 * sym + 14);
    if (type === 2 && shndx !== 0xfff1) relocs.push(rOffset);
  }
}
relocs.sort((a, b) => a - b);
for (let i = 0; i < relocs.length; i++) {
  if (relocs[i] + 4 > image.length) throw new Error(`relocation ${relocs[i].toString(16)} is outside the image`);
  if (i > 0 && relocs[i] <= relocs[i - 1]) throw new Error(`relocations out of order at ${relocs[i].toString(16)}`);
}
const entry = elf.readUInt32LE(0x18);
if ((entry & 1) === 0 || entry > image.length) throw new Error(`bad ELF entry ${entry.toString(16)}`);
const elfEnd = Math.max(...sections.filter((s) => s.flags & 2).map((s) => s.addr + s.size));
if (elfEnd !== image.length) throw new Error(`image is ${image.length} bytes, ELF occupies ${elfEnd} (.bss missing?)`);
let abiMinor = 0;
for (const s of sections) {
  if (s.type !== 2) continue; // SHT_SYMTAB
  const strtab = sections[s.link].off;
  for (let at = s.off; at < s.off + s.size; at += s.entsize || 16) {
    const nameOff = elf.readUInt32LE(at);
    const value = elf.readUInt32LE(at + 4);
    let end = strtab + nameOff;
    while (elf[end] !== 0) end++;
    if (elf.toString('latin1', strtab + nameOff, end) === 'WP2_ABI_MINOR') {
      if (value + 2 > image.length) throw new Error('WP2_ABI_MINOR lies outside the image');
      abiMinor = image.readUInt16LE(value);
    }
  }
}

// ---- 4. pack (WP2A) ----
const name = Buffer.from(NAME, 'utf8');
if (name.length < 1 || name.length > 23) throw new Error('name must be 1..23 UTF-8 bytes');
if (image.length > 0x20000) throw new Error(`image is ${image.length} bytes; the region holds ${0x20000}`);
if (!(entry - 1 >= 0 && entry - 1 < image.length)) throw new Error('entry is outside the image');
// The image starts with the app icon: "WP2I", version 1, CF 5, 96x96, 0, size 96*96*3, then pixels.
if (image.toString('latin1', 0, 4) !== 'WP2I' || image.readUInt8(4) !== 1 || image.readUInt8(5) !== 5 ||
    image.readUInt16LE(6) !== 96 || image.readUInt16LE(8) !== 96 || image.readUInt16LE(10) !== 0 ||
    image.readUInt32LE(12) !== 96 * 96 * 3) {
  throw new Error('image does not start with a 96x96 WP2I app icon (WP2_ICON missing?)');
}
const table = Buffer.alloc(4 * relocs.length);
relocs.forEach((r, i) => table.writeUInt32LE(r, 4 * i));
const HEADER = 64;
const header = Buffer.alloc(HEADER);
header.write('WP2A', 0, 'latin1');
header.writeUInt16LE(1, 4); // ABI 1
header.writeUInt8(0, 6); // kind: app
header.writeUInt8(abiMinor & 0xff, 7);
name.copy(header, 8);
header.writeUInt32LE(VERSION >>> 0, 32);
header.writeUInt32LE(image.length, 36);
header.writeUInt32LE(entry - 1, 40);
header.writeUInt32LE(relocs.length, 44);
header.writeUInt32LE(crc32(Buffer.concat([image, table])), 48);
header.writeUInt32LE(crc32(header.subarray(0, 0x34)), 52);
const pkg = Buffer.concat([header, image, table]);

// ---- 5. check what we wrote (same checks as wp2apps parse) ----
if (pkg.readUInt32LE(52) !== crc32(pkg.subarray(0, 0x34))) throw new Error('header CRC mismatch');
if (pkg.readUInt32LE(48) !== crc32(pkg.subarray(HEADER, HEADER + image.length + table.length))) throw new Error('image CRC mismatch');
if (pkg.readUInt32LE(36) !== image.length || pkg.readUInt32LE(40) !== entry - 1 || pkg.readUInt32LE(44) !== relocs.length) throw new Error('header fields mismatch');
if (pkg.subarray(56, 64).some((b) => b !== 0)) throw new Error('reserved header bytes are not zero');
mkdirSync(dirname(OUT), { recursive: true });
writeFileSync(OUT, pkg);
console.log(JSON.stringify({
  output: OUT,
  package_bytes: pkg.length,
  name: NAME,
  version: VERSION,
  abi: 1,
  abi_minor: abiMinor,
  entry: entry - 1,
  image_size: image.length,
  relocs: relocs.length,
  icon: 'WP2I 96x96 CF5 (27664 B)',
  region_limit: 0x20000,
}, null, 2));
