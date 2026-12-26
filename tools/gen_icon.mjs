// Builds assets/icon.wp2icon (the 96x96 app icon, WP2I descriptor: RGB565 LE + A8, 4x4 ordered dither)
// from the same design as icon.svg. Needs @napi-rs/canvas:
//   WP2_NODE_DIR=<folder with node_modules> node tools/gen_icon.mjs
import { createRequire } from 'node:module';
import fs from 'fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const nm = process.env.WP2_NODE_DIR || '/tmp/wp2-font';
const req = createRequire(nm + '/x.js');
const { createCanvas } = req('@napi-rs/canvas');

const S = 96;
const cv = createCanvas(S, S);
const g = cv.getContext('2d');

// gradient circle
let grad = g.createLinearGradient(0.12 * S, 0.05 * S, 0.88 * S, 0.95 * S);
grad.addColorStop(0, '#FFA24C');
grad.addColorStop(0.5, '#FF6600');
grad.addColorStop(1, '#D94800');
g.fillStyle = grad;
g.beginPath();
g.arc(48, 48, 48, 0, Math.PI * 2);
g.fill();

// top-left sheen
const sheen = g.createRadialGradient(0.32 * S, 0.18 * S, 0, 0.32 * S, 0.18 * S, 0.75 * S);
sheen.addColorStop(0, 'rgba(255,255,255,0.34)');
sheen.addColorStop(0.6, 'rgba(255,255,255,0.06)');
sheen.addColorStop(1, 'rgba(255,255,255,0)');
g.fillStyle = sheen;
g.beginPath();
g.arc(48, 48, 48, 0, Math.PI * 2);
g.fill();

// thin rim
g.strokeStyle = 'rgba(255,255,255,0.18)';
g.lineWidth = 2;
g.beginPath();
g.arc(48, 48, 46, 0, Math.PI * 2);
g.stroke();

// white chat bubble with soft shadow, then its tail, then the orange X
g.save();
g.shadowColor = 'rgba(0,0,0,0.28)';
g.shadowOffsetY = 2;
g.shadowBlur = 3.2;
g.fillStyle = '#fff';
g.beginPath();
g.roundRect(21, 26, 54, 36, 11);
g.fill();
g.restore();
g.fillStyle = '#fff';
g.beginPath();
g.moveTo(38, 60);
g.lineTo(38, 72);
g.lineTo(49, 60);
g.closePath();
g.fill();

g.strokeStyle = '#E85C00';
g.lineWidth = 5.2;
g.lineCap = 'round';
g.beginPath();
g.moveTo(40, 36);
g.lineTo(56, 52);
g.moveTo(56, 36);
g.lineTo(40, 52);
g.stroke();

// RGBA -> CF 5 (RGB565 LE + A8), straight alpha, 4x4 Bayer dither
const BAYER = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5];
const d = g.getImageData(0, 0, S, S).data;
const px = Buffer.alloc(S * S * 3);
for (let y = 0; y < S; y++) {
  for (let x = 0; x < S; x++) {
    const i = (y * S + x) * 4;
    const r = d[i], gg = d[i + 1], b = d[i + 2], a = d[i + 3];
    const t = (BAYER[(y & 3) * 4 + (x & 3)] + 0.5) / 16;
    const c = a
      ? (Math.min(31, Math.floor((r * 31) / 255 + t)) << 11) |
        (Math.min(63, Math.floor((gg * 63) / 255 + t)) << 5) |
        Math.min(31, Math.floor((b * 31) / 255 + t))
      : 0;
    const o = (y * S + x) * 3;
    px[o] = c & 0xff;
    px[o + 1] = (c >> 8) & 0xff;
    px[o + 2] = a;
  }
}
const header = Buffer.alloc(16);
header.write('WP2I', 0, 'latin1');
header[4] = 1; // version
header[5] = 5; // CF true-colour + alpha
header.writeUInt16LE(S, 6);
header.writeUInt16LE(S, 8);
header.writeUInt16LE(0, 10);
header.writeUInt32LE(S * S * 3, 12);
const out = join(root, 'assets', 'icon.wp2icon');
fs.writeFileSync(out, Buffer.concat([header, px]));
const png = join(root, 'build', 'icon_preview.png');
fs.mkdirSync(dirname(png), { recursive: true });
fs.writeFileSync(png, cv.toBuffer('image/png'));
console.log(`${out}: WP2I 96x96 CF5, ${16 + px.length} bytes; preview ${png}`);
