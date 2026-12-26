// Generates one Vazirmatn bitmap font table for the watch app (SIL OFL 1.1), with packed rows:
// glyph rows up to 8 px wide are stored as u8, up to 16 px as u16, the rest as u32 (about 60% smaller than u32).
// Usage: node tools/gen_font.mjs <font.ttf> <size> <baseline> <line_h> <out.rs>
// Needs fontkit and @napi-rs/canvas: set WP2_NODE_DIR to the folder that holds node_modules (default /tmp/wp2-font).
import { createRequire } from 'node:module';
import fs from 'fs';
const nm = process.env.WP2_NODE_DIR || '/tmp/wp2-font';
const req = createRequire(nm.replace(/\/?$/, '/') + 'x.js');
const fontkit = req('fontkit');
const { createCanvas, Path2D } = req('@napi-rs/canvas');

const FONT_PATH = process.argv[2];
const SIZE = parseFloat(process.argv[3] || '20');
const BASELINE = parseInt(process.argv[4] || '18', 10);
const LINE_H = parseInt(process.argv[5] || '30', 10);
const OUT = process.argv[6];
if (!FONT_PATH || !OUT) {
  console.error('usage: node tools/gen_font.mjs <font.ttf> <size> <baseline> <line_h> <out.rs>');
  process.exit(1);
}
const THRESH = 104;
const MAX_W = 32; // row masks are up to u32
const font = fontkit.openSync(FONT_PATH);
const UPEM = font.unitsPerEm;
const scale = SIZE / UPEM;
const ids = (t) => font.layout(t).glyphs.map((g) => g.id);
const WEIGHT = (FONT_PATH.match(/Vazirmatn-(\w+)\.ttf/) || [0, 'Bold'])[1];

const BASES = ['ء','آ','أ','ؤ','إ','ئ','ا','ب','پ','ت','ث','ج','چ','ح','خ','د','ذ','ر','ز','ژ','س','ش','ص','ض','ط','ظ','ع','غ','ف','ق','ک','گ','ل','م','ن','و','ه','ی','ة'];
const LIG_ALEFFS = ['ا', 'آ', 'أ', 'إ'];
const EXTRA_CHARS = ['،', '؛', '؟', '٪', 'ـ', '…', '«', '»', '·', '•', '۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹', '٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩'];

// ---- collect font glyph ids ----
const formIds = {};
const ligIds = [];
for (const b of BASES) {
  const iso = ids(b)[0];
  const fin = ids('ب' + b)[0];
  const iniRun = ids(b + 'ب');
  const ini = iniRun[iniRun.length - 1];
  const medRun = ids('ب' + b + 'ب');
  const med = medRun.length === 3 ? medRun[1] : iso;
  formIds[b] = { iso, fin, ini, med };
}
for (const a of LIG_ALEFFS) ligIds.push([ids('ل' + a)[0], ids('ب' + 'ل' + a)[0]]);
const extraFontIds = EXTRA_CHARS.map((c) => ids(c)[0]);

// Order: ASCII 32..126 first (index = code - 32), then the rest.
const order = [];
const indexOfFont = new Map();
function addFontId(id) {
  if (!indexOfFont.has(id)) { indexOfFont.set(id, order.length); order.push(id); }
  return indexOfFont.get(id);
}
for (let c = 32; c < 127; c++) addFontId(ids(String.fromCharCode(c))[0]);
for (const b of BASES) { const f = formIds[b]; addFontId(f.iso); addFontId(f.fin); addFontId(f.ini); addFontId(f.med); }
for (const p of ligIds) { addFontId(p[0]); addFontId(p[1]); }
for (const id of extraFontIds) addFontId(id);
const SPACE_GLYPH = indexOfFont.get(ids(' ')[0]);

// ---- rasterize each unique font glyph ----
function rasterize(fontId) {
  const g = font.getGlyph(fontId);
  const W = 80, H = 72, ox = 32, oy = 46;
  const cv = createCanvas(W, H); const ctx = cv.getContext('2d');
  ctx.clearRect(0, 0, W, H);
  ctx.save(); ctx.translate(ox, oy); ctx.scale(scale, -scale); ctx.fillStyle = '#fff';
  const svg = g.path.toSVG();
  if (svg) ctx.fill(new Path2D(svg), 'nonzero');
  ctx.restore();
  const img = ctx.getImageData(0, 0, W, H).data;
  let x0 = W, x1 = -1, y0 = H, y1 = -1;
  const bits = new Uint8Array(W * H);
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    const a = img[(y * W + x) * 4 + 3];
    if (a >= THRESH) { bits[y * W + x] = 1; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; }
  }
  const adv = Math.max(1, Math.round(g.advanceWidth * scale));
  if (x1 < 0) return { adv, w: 0, h: 0, x: 0, y: 0, rows: [] };
  const w = x1 - x0 + 1, h = y1 - y0 + 1;
  if (w > MAX_W || h > 52) throw new Error(`glyph ${fontId} too big ${w}x${h}`);
  const rows = [];
  for (let yy = 0; yy < h; yy++) {
    let m = 0;
    for (let xx = 0; xx < w; xx++) if (bits[(y0 + yy) * W + (x0 + xx)]) m = (m | (1 << xx)) >>> 0;
    rows.push(m);
  }
  return { adv, w, h, x: x0 - ox, y: y0 - oy, rows };
}
const glyphs = order.map(rasterize);
glyphs[SPACE_GLYPH].adv = Math.max(4, Math.round(SIZE * 0.37));
const NONE = 0xFFFF;
const gi = (fontId) => indexOfFont.get(fontId);

// ---- font metrics ----
let maxAscent = 0, maxDescent = 0, maxW = 0, maxH = 0, rowsTotal = 0;
for (const g of glyphs) {
  if (!g.h) continue;
  maxAscent = Math.max(maxAscent, -g.y);
  maxDescent = Math.max(maxDescent, g.y + g.h);
  maxW = Math.max(maxW, g.w);
  maxH = Math.max(maxH, g.h);
  rowsTotal += g.h;
}
if (maxAscent > BASELINE || maxDescent > LINE_H - BASELINE) {
  throw new Error(`baseline ${BASELINE} / line_h ${LINE_H} too small for ascent ${maxAscent} / descent ${maxDescent}`);
}
// Visual centre of a text line from its top: centre of the capital H box above the baseline.
const hg = glyphs['H'.charCodeAt(0) - 32];
const VC = Math.round(BASELINE + hg.y + hg.h / 2);

// ---- tables ----
const letters = [];
const dirs = new Array(glyphs.length).fill(0);
for (let c = 48; c <= 57; c++) dirs[c - 32] = 2;
for (let c = 65; c <= 90; c++) dirs[c - 32] = 2;
for (let c = 97; c <= 122; c++) dirs[c - 32] = 2;
for (const b of BASES) {
  const f = formIds[b];
  const iso = gi(f.iso), fin = gi(f.fin), ini = gi(f.ini), med = gi(f.med);
  const hasFin = f.fin !== f.iso, hasIni = f.ini !== f.iso, hasMed = hasIni && hasFin && f.med !== f.iso;
  letters.push({ base: b, isol: iso, fina: hasFin ? fin : NONE, init: hasIni ? ini : NONE, medi: hasMed ? med : NONE });
  for (const id of [iso, fin, ini, med]) dirs[id] = 1;
}
const lamAlef = [];
for (const p of ligIds) { const a = gi(p[0]), b = gi(p[1]); lamAlef.push(a, b); dirs[a] = 1; dirs[b] = 1; }
const extraEntries = EXTRA_CHARS.map((c, i) => [c, gi(extraFontIds[i])]);
for (const [c, g] of extraEntries) {
  const code = c.codePointAt(0);
  if (code === 0x060C || code === 0x061B || code === 0x061F) dirs[g] = 1;
  if ((code >= 0x06F0 && code <= 0x06F9) || (code >= 0x0660 && code <= 0x0669)) dirs[g] = 2;
}
extraEntries.sort((a, b) => a[0].codePointAt(0) - b[0].codePointAt(0));
const lettersSorted = [...letters].sort((a, b) => a.base.codePointAt(0) - b.base.codePointAt(0));

// ---- Rust output: one pool per row width ----
const pools = [[], [], []]; // 8, 16, 32
const offs = [], kinds = [];
for (const g of glyphs) {
  const kind = g.w <= 8 ? 0 : g.w <= 16 ? 1 : 2;
  kinds.push(kind);
  offs.push(pools[kind].length);
  for (const r of g.rows) pools[kind].push(r & (kind === 0 ? 0xff : kind === 1 ? 0xffff : 0xffffffff));
}
const hex = (v, k) => '0x' + (v >>> 0).toString(16).padStart(k === 0 ? 2 : k === 1 ? 4 : 8, '0');
function pool(name, kind, type) {
  const p = pools[kind];
  if (!p.length) return `pub static ${name}: [${type}; 0] = [];\n`;
  let s = `pub static ${name}: [${type}; ${p.length}] = [\n`;
  for (let i = 0; i < p.length; i += 16) s += '    ' + p.slice(i, i + 16).map((v) => hex(v, kind)).join(', ') + ',\n';
  return s + '];\n';
}
const poolBytes = pools[0].length + pools[1].length * 2 + pools[2].length * 4;
let rs = '';
rs += `// Generated from Vazirmatn ${WEIGHT} ${SIZE}px (SIL OFL 1.1) by tools/gen_font.mjs. Do not edit.\n`;
rs += `pub const NONE: u16 = 0xFFFF;\n`;
rs += `pub const SPACE_GLYPH: u16 = ${SPACE_GLYPH};\n`;
rs += `pub const NEWLINE_GLYPH: u16 = ${glyphs.length};\n`;
rs += `pub const BASELINE: i32 = ${BASELINE};\n`;
rs += `pub const LINE_H: i32 = ${LINE_H};\n`;
rs += `pub const VC: i32 = ${VC};\n`;
rs += `\nuse crate::text::{Glyph, Letter};\n`;
rs += `pub static GLYPHS: [Glyph; ${glyphs.length}] = [\n`;
for (let i = 0; i < glyphs.length; i++) {
  const g = glyphs[i];
  rs += `    Glyph { adv: ${g.adv}, w: ${g.w}, h: ${g.h}, x: ${g.x}, y: ${g.y}, off: ${offs[i]}, kind: ${kinds[i]} },\n`;
}
rs += `];\n\n`;
rs += pool('ROWS8', 0, 'u8') + pool('ROWS16', 1, 'u16') + pool('ROWS32', 2, 'u32') + '\n';
rs += `pub static DIRS: [u8; ${dirs.length}] = [${dirs.join(', ')}];\n`;
rs += `\npub static LETTERS: [Letter; ${lettersSorted.length}] = [\n`;
for (const l of lettersSorted) {
  const p = (v) => (v === NONE ? 'NONE' : String(v));
  rs += `    Letter { base: '\\u{${l.base.codePointAt(0).toString(16).toUpperCase()}}', isol: ${l.isol}, fina: ${p(l.fina)}, init: ${p(l.init)}, medi: ${p(l.medi)} },\n`;
}
rs += `];\n`;
rs += `/// Lam + alef ligatures, for alef U+0627, U+0622, U+0623, U+0625: isolated, final.\npub static LAM_ALEF: [u16; ${lamAlef.length}] = [${lamAlef.join(', ')}];\n`;
rs += `pub static EXTRA: [(char, u16); ${extraEntries.length}] = [\n`;
for (const [c, g] of extraEntries) rs += `    ('\\u{${c.codePointAt(0).toString(16).toUpperCase()}}', ${g}),\n`;
rs += `];\n`;
fs.writeFileSync(OUT, rs);
console.log(`${OUT}: Vazirmatn ${WEIGHT} ${SIZE}px, ${glyphs.length} glyphs, ${rowsTotal} rows -> ${poolBytes} B (8:${pools[0].length} 16:${pools[1].length} 32:${pools[2].length}), ascent ${maxAscent}, descent ${maxDescent}, VC ${VC}, baseline ${BASELINE}, line ${LINE_H}`);
