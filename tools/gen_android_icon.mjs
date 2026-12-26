// Builds the Android launcher icon into phone/res from the same design as icon.svg:
// legacy mipmap PNGs (ic_launcher.png) and the adaptive icon (background gradient + bubble/X foreground).
// Needs @napi-rs/canvas:
//   WP2_NODE_DIR=<folder with node_modules> node tools/gen_android_icon.mjs
import { createRequire } from 'node:module';
import fs from 'fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const nm = process.env.WP2_NODE_DIR || '/tmp/wp2-font';
const req = createRequire(nm + '/x.js');
const { createCanvas } = req('@napi-rs/canvas');
const res = join(root, 'phone', 'res');

// Full icon on a 96-unit grid (same drawing as icon.svg / gen_icon.mjs): gradient disc, sheen, rim, bubble, X.
function drawFull(g, S) {
  g.save();
  g.scale(S / 96, S / 96);
  let grad = g.createLinearGradient(0.12 * 96, 0.05 * 96, 0.88 * 96, 0.95 * 96);
  grad.addColorStop(0, '#FFA24C');
  grad.addColorStop(0.5, '#FF6600');
  grad.addColorStop(1, '#D94800');
  g.fillStyle = grad;
  g.beginPath();
  g.arc(48, 48, 48, 0, Math.PI * 2);
  g.fill();

  const sheen = g.createRadialGradient(0.32 * 96, 0.18 * 96, 0, 0.32 * 96, 0.18 * 96, 0.75 * 96);
  sheen.addColorStop(0, 'rgba(255,255,255,0.34)');
  sheen.addColorStop(0.6, 'rgba(255,255,255,0.06)');
  sheen.addColorStop(1, 'rgba(255,255,255,0)');
  g.fillStyle = sheen;
  g.beginPath();
  g.arc(48, 48, 48, 0, Math.PI * 2);
  g.fill();

  g.strokeStyle = 'rgba(255,255,255,0.18)';
  g.lineWidth = 2;
  g.beginPath();
  g.arc(48, 48, 46, 0, Math.PI * 2);
  g.stroke();

  drawBubble(g);
  g.restore();
}

// White chat bubble with soft shadow, its tail, then the orange X (96-unit grid).
function drawBubble(g) {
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
}

// Adaptive foreground on a 108-unit grid: the bubble + X scaled 1.08 around the centre (inside the 72-unit safe zone).
function drawForeground(g, S) {
  g.save();
  g.scale(S / 108, S / 108);
  g.translate(54, 54);
  g.scale(1.08, 1.08);
  g.translate(-48, -48);
  drawBubble(g);
  g.restore();
}

const LEGACY = { mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 };
const FG = { mdpi: 108, hdpi: 162, xhdpi: 216, xxhdpi: 324, xxxhdpi: 432 };

for (const [dpi, px] of Object.entries(LEGACY)) {
  const dir = join(res, `mipmap-${dpi}`);
  fs.mkdirSync(dir, { recursive: true });
  const cv = createCanvas(px, px);
  drawFull(cv.getContext('2d'), px);
  fs.writeFileSync(join(dir, 'ic_launcher.png'), cv.toBuffer('image/png'));
}
for (const [dpi, px] of Object.entries(FG)) {
  const dir = join(res, `mipmap-${dpi}`);
  fs.mkdirSync(dir, { recursive: true });
  const cv = createCanvas(px, px);
  drawForeground(cv.getContext('2d'), px);
  fs.writeFileSync(join(dir, 'ic_launcher_fg.png'), cv.toBuffer('image/png'));
}

fs.mkdirSync(join(res, 'drawable'), { recursive: true });
fs.writeFileSync(join(res, 'drawable', 'ic_launcher_bg.xml'), `<?xml version="1.0" encoding="utf-8"?>
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item>
        <shape android:shape="rectangle">
            <gradient
                android:angle="315"
                android:startColor="#FFA24C"
                android:centerColor="#FF6600"
                android:endColor="#D94800" />
        </shape>
    </item>
    <item>
        <shape android:shape="rectangle">
            <gradient
                android:type="radial"
                android:centerX="0.32"
                android:centerY="0.18"
                android:gradientRadius="60dp"
                android:startColor="#57FFFFFF"
                android:endColor="#00FFFFFF" />
        </shape>
    </item>
</layer-list>
`);

fs.mkdirSync(join(res, 'mipmap-anydpi-v26'), { recursive: true });
fs.writeFileSync(join(res, 'mipmap-anydpi-v26', 'ic_launcher.xml'), `<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_bg" />
    <foreground android:drawable="@mipmap/ic_launcher_fg" />
</adaptive-icon>
`);

// Preview of how the adaptive icon looks masked to a circle (for checking by eye; not shipped).
const prev = createCanvas(432, 432);
const pg = prev.getContext('2d');
pg.fillStyle = '#FF6600';
pg.fillRect(0, 0, 432, 432);
const lg = pg.createLinearGradient(0, 0, 432, 432);
lg.addColorStop(0, '#FFA24C');
lg.addColorStop(0.5, '#FF6600');
lg.addColorStop(1, '#D94800');
pg.fillStyle = lg;
pg.fillRect(0, 0, 432, 432);
drawForeground(pg, 432);
pg.globalCompositeOperation = 'destination-in';
pg.beginPath();
pg.arc(216, 216, 216, 0, Math.PI * 2);
pg.fill();
const outPrev = join(root, 'build', 'android_icon_preview.png');
fs.mkdirSync(dirname(outPrev), { recursive: true });
fs.writeFileSync(outPrev, prev.toBuffer('image/png'));
console.log(`phone/res icons written; preview ${outPrev}`);
