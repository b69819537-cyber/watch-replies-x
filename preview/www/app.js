// Watch Replies FA — live preview page.
//
// worker.js runs the real app (src/main.rs -> wp2_preview.wasm). This file is the
// "watch body" (screen, touch, the single crown button, vibration display) plus a small
// simulated Android companion that speaks the app's text protocol and receives the
// binary voice-note frames (0xA5 ...), decodes them to a playable audio bubble.

import { WRLANGS } from './langs.js';

const W = 466, H = 466;
const EV_TAIL = 0, EV_HEAD = 1, RX_TAIL = 2, RX_HEAD = 3, TX_TAIL = 4, TX_HEAD = 5, FLAGS = 6, WAKE = 7;
const EV_SLOTS = 64, EV_I32 = 256 / 4;
const RX_OFF = 2048, TX_OFF = 12288, RING = 8192;
const SAB_SIZE = 20480;
const EV_TOUCH_DOWN = 1, EV_TOUCH_UP = 2, EV_CROWN = 3, EV_BUTTON = 4, EV_PAUSE = 5, EV_RESUME = 6;
const MAX_TEXT_BYTES = 600;

const enc = new TextEncoder();
const dec = new TextDecoder('utf-8');
const $ = (id) => document.getElementById(id);

const screenEl = $('screen');
const ctx = screenEl.getContext('2d');
const img = ctx.createImageData(W, H);

const PRESETS = [
  { label: 'سارا · واتساپ · پیام کوتاه', app: 'whatsapp', sender: 'سارا', text: 'سلام! رسیدی خونه؟ اگه می‌تونی یه زنگ به من بزن، منتظرم.' },
  { label: 'علی · تلگرام · پیام بلند (اسکرول با تاج)', app: 'telegram', sender: 'علی', text: 'سلام خوبی؟ امروز جلسه خیلی طول کشید و تازه رسیدم خونه. فردا صبح باید ساعت هفت بیدار شم برم دفتر. یادت نره فردا قرارمون ساعت ده است توی کافه همیشگی. اگه بتونی زودتر بیای خیلی خوب میشه. راستی بلیط قطار رو گرفتم برای پنجشنبه شب. شنبه هم باید برم دفتر بیمه و کارها رو مرتب کنم. شب بخیر و مراقب خودت باش.' },
  { label: 'بانک · پیامک · کد تایید', app: 'sms', sender: 'بانک', text: 'کد تایید شما: ۴۸۲۹۱. این کد را در اختیار دیگران قرار ندهید.' },
  { label: 'مریم · اینستاگرام', app: 'instagram', sender: 'مریم', text: 'عکس جدیدت رو دیدم، خیلی قشنگ شده! تبریک میگم.' },
  { label: 'مدیر · ایکس', app: 'x', sender: 'مدیر', text: 'لطفاً گزارش امروز را تا ساعت ۱۸ ارسال کنید.' },
  { label: 'رضا · دیسکورد', app: 'discord', sender: 'رضا', text: 'فردا شب گیم می‌زنیم؟ همه هستن، تو هم بیا.' },
  { label: 'Wang · تلگرام · چینی (تصویر هر زبان)', app: 'telegram', sender: 'Wang', text: '你好！明天我们几点见面？我下午三点有空，到时候在咖啡馆见吧。' },
  { label: 'Ivan · واتساپ · روسی', app: 'whatsapp', sender: 'Ivan', text: 'Привет! Как дела? Ты уже дома? Позвони мне, когда сможешь.' },
  { label: 'Rahul · تلگرام · هندی', app: 'telegram', sender: 'Rahul', text: 'नमस्ते! क्या तुम कल शाम को खाली हो? हम कैफ़े में मिल सकते हैं।' },
  { label: 'Maria · واتساپ · اسپانیایی', app: 'whatsapp', sender: 'Maria', text: '¡Hola! ¿Ya llegaste a casa? Llámame cuando puedas, por favor.' },
];

let sab = null, I32 = null, U8 = null;
let worker = null, exited = false, paused = false, ready = false;
let frames = 0;
let overlayAction = null;

// phone simulator state
let connected = true;
let phoneTheme = 0, phoneVib = true;
let phoneLang = 0; // chosen language id (index into WRLANGS): drives the phone UI and the watch UI
let msgSeq = 0;
let pendingMsg = null;
let vn = null; // voice note being received: { id, total, ms, parts, got, nextSeq }
const replyRx = new Map();

// ---------- overlay ----------

function showOverlay(title, text, btnLabel, action) {
  $('overlayTitle').textContent = title;
  $('overlayText').textContent = text || '';
  const btn = $('overlayBtn');
  if (btnLabel) {
    btn.hidden = false;
    btn.textContent = btnLabel;
  } else {
    btn.hidden = true;
  }
  overlayAction = action || null;
  $('overlay').hidden = false;
}

function hideOverlay() {
  $('overlay').hidden = true;
  overlayAction = null;
}

// ---------- shared memory: watch input + phone frames ----------

function pushEvent(kind, x = 0, y = 0, delta = 0) {
  const tail = Atomics.load(I32, EV_TAIL);
  const slot = EV_I32 + (tail % EV_SLOTS) * 4;
  I32[slot] = kind;
  I32[slot + 1] = x & 0xffff;
  I32[slot + 2] = y & 0xffff;
  I32[slot + 3] = delta & 0xffff;
  Atomics.add(I32, EV_TAIL, 1);
  Atomics.add(I32, WAKE, 1);
  Atomics.notify(I32, WAKE, 1);
}

function ringWrite(off, counter, bytes) {
  const start = counter % RING;
  const first = Math.min(bytes.length, RING - start);
  U8.set(bytes.subarray(0, first), off + start);
  if (first < bytes.length) U8.set(bytes.subarray(first), off);
}

function pushFrame(off, tailIdx, headIdx, payload) {
  const len = payload.length;
  if (len === 0 || len > 128) return false;
  const tail = Atomics.load(I32, tailIdx);
  const head = Atomics.load(I32, headIdx);
  if (tail - head + len + 2 > RING) return false;
  const framed = new Uint8Array(2 + len);
  framed[0] = len & 0xff;
  framed[1] = (len >> 8) & 0xff;
  framed.set(payload, 2);
  ringWrite(off, tail, framed);
  Atomics.add(I32, tailIdx, framed.length);
  Atomics.add(I32, WAKE, 1);
  Atomics.notify(I32, WAKE, 1);
  return true;
}

function popFrame(off, headIdx, tailIdx) {
  const head = Atomics.load(I32, headIdx);
  const tail = Atomics.load(I32, tailIdx);
  if (tail - head < 2) return null;
  const len = U8[off + (head % RING)] | (U8[off + ((head + 1) % RING)] << 8);
  if (tail - head < 2 + len) return null;
  const out = new Uint8Array(len);
  for (let i = 0; i < len; i++) out[i] = U8[off + ((head + 2 + i) % RING)];
  Atomics.store(I32, headIdx, head + 2 + len);
  return out;
}

// ---------- watch body: touch, crown, buttons ----------

function tap(x, y) {
  if (paused || exited) return;
  pushEvent(EV_TOUCH_DOWN, x, y, 0);
  setTimeout(() => pushEvent(EV_TOUCH_UP, x, y, 0), 70);
}

function crown(delta) {
  if (paused || exited) return;
  pushEvent(EV_CROWN, 0, 0, delta);
}

function pressButton() {
  if (exited) return;
  pushEvent(EV_BUTTON);
}

function pauseScreen() {
  if (paused || exited) return;
  paused = true;
  pushEvent(EV_PAUSE);
  showOverlay('صفحه خاموش است', 'برنامه در حالت توقف است؛ تک‌دکمهٔ تاج برنامه را می‌بندد.', 'روشن‌کردن صفحه', resumeScreen);
}

function resumeScreen() {
  if (!paused) return;
  paused = false;
  hideOverlay();
  pushEvent(EV_RESUME);
}

// ---------- simulated phone ----------

function setConnected(on) {
  connected = on;
  if (on) Atomics.or(I32, FLAGS, 1);
  else Atomics.and(I32, FLAGS, ~1);
  $('connToggle').checked = on;
  const tag = $('phoneState');
  tag.textContent = on ? 'متصل' : 'قطع';
  tag.className = 'tag ' + (on ? 'on' : 'off');
  Atomics.add(I32, WAKE, 1);
  Atomics.notify(I32, WAKE, 1);
  addLog('sys', on ? 'گوشی به ساعت وصل شد' : 'گوشی از ساعت قطع شد');
  if (on && pendingMsg) setTimeout(() => { if (connected && pendingMsg) deliverMessage(pendingMsg); }, 150);
}

function toFa(n) {
  return String(n).replace(/\d/g, (d) => '۰۱۲۳۴۵۶۷۸۹'[d]);
}

function updateCount() {
  const n = enc.encode($('msgText').value).length;
  $('charCount').textContent = toFa(n) + ' / ۶۰۰ بایت';
  $('charCount').style.color = n > MAX_TEXT_BYTES ? 'var(--red)' : '';
}

function addChat(side, text, meta = '') {
  const chat = $('chat');
  const empty = chat.querySelector('.empty');
  if (empty) empty.remove();
  const el = document.createElement('div');
  el.className = 'bubble ' + (side === 'watch' ? 'from-watch' : 'from-phone');
  el.dir = 'auto';
  if (meta) {
    const m = document.createElement('span');
    m.className = 'meta';
    m.textContent = meta;
    el.appendChild(m);
  }
  const b = document.createElement('div');
  b.className = 'text';
  b.textContent = text;
  el.appendChild(b);
  chat.appendChild(el);
  while (chat.children.length > 40) chat.firstChild.remove();
  chat.scrollTop = chat.scrollHeight;
}

// ---------- voice notes: binary ADPCM frames -> PCM -> WAV player ----------

const ADPCM_STEPS = [
  7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97,
  107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
  876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871,
  5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623,
  27086, 29794, 32767,
];
const ADPCM_INDEX = [-1, -1, -1, -1, 2, 4, 6, 8];

// Same block format as cmf_wp2_app::adpcm: 3-byte header (predictor i16 LE, step index u8), then
// 4-bit codes low-nibble first; 123 bytes = 240 samples (30 ms at 8 kHz).
function decodeAdpcm(bytes) {
  const out = [];
  let pos = 0;
  while (pos + 3 <= bytes.length) {
    const end = Math.min(pos + 123, bytes.length);
    let predictor = (bytes[pos] | (bytes[pos + 1] << 8)) << 16 >> 16;
    let index = bytes[pos + 2];
    if (index > 88) break;
    for (let i = pos + 3; i < end; i++) {
      const b = bytes[i];
      for (let half = 0; half < 2; half++) {
        const code = half === 0 ? b & 0x0f : b >> 4;
        const step = ADPCM_STEPS[index];
        let diff = step >> 3;
        if (code & 4) diff += step;
        if (code & 2) diff += step >> 1;
        if (code & 1) diff += step >> 2;
        predictor += code & 8 ? -diff : diff;
        predictor = Math.max(-32768, Math.min(32767, predictor));
        index = Math.max(0, Math.min(88, index + ADPCM_INDEX[code & 7]));
        out.push(predictor);
      }
    }
    pos = end;
  }
  return Int16Array.from(out);
}

function wavFromPcm(pcm, rate) {
  const dataLen = pcm.length * 2;
  const buf = new ArrayBuffer(44 + dataLen);
  const dv = new DataView(buf);
  const tag = (off, s) => {
    for (let i = 0; i < s.length; i++) dv.setUint8(off + i, s.charCodeAt(i));
  };
  tag(0, 'RIFF');
  dv.setUint32(4, 36 + dataLen, true);
  tag(8, 'WAVE');
  tag(12, 'fmt ');
  dv.setUint32(16, 16, true);
  dv.setUint16(20, 1, true);
  dv.setUint16(22, 1, true);
  dv.setUint32(24, rate, true);
  dv.setUint32(28, rate * 2, true);
  dv.setUint16(32, 2, true);
  dv.setUint16(34, 16, true);
  tag(36, 'data');
  dv.setUint32(40, dataLen, true);
  for (let i = 0; i < pcm.length; i++) dv.setInt16(44 + i * 2, pcm[i], true);
  return buf;
}

function onVoiceFrame(frame) {
  if (frame.length < 3) return;
  const seq = frame[1];
  const n = Math.min(frame[2], frame.length - 3);
  if (!vn) {
    addLog('sys', 'فریم ویس بدون شروع CMD:VN آمد؛ نادیده گرفته شد');
    return;
  }
  if (seq % 12 === 0 || n < 125) addLog('w2p', `[ویس] seq=${seq} ${n} بایت ADPCM`);
  if (seq !== vn.nextSeq) addLog('sys', `ترتیب فریم‌های ویس به هم خورد (انتظار ${vn.nextSeq}، دریافت ${seq})`);
  vn.nextSeq = (seq + 1) & 0xff;
  vn.parts.push(frame.slice(3, 3 + n));
  vn.got += n;
  if (vn.got >= vn.total) finishVoice();
}

function finishVoice() {
  const v = vn;
  vn = null;
  const all = new Uint8Array(v.total);
  let p = 0;
  for (const part of v.parts) {
    const take = Math.min(part.length, all.length - p);
    all.set(part.subarray(0, take), p);
    p += take;
  }
  if (p !== v.total) {
    addLog('sys', `ویس ناقص ماند: ${p} از ${v.total} بایت`);
    return;
  }
  const pcm = decodeAdpcm(all);
  const secs = pcm.length / 8000;
  addLog('sys', `ویس کامل شد: ${all.length} بایت در ${v.parts.length} فریم، ${secs.toFixed(2)} ثانیه صدا`);
  addVoiceChat(v, pcm, secs);
  setTimeout(() => {
    pushToWatch('VN_OK|' + v.ms);
    addLog('sys', 'ویس رمزگشایی شد؛ گوشی آن را مستقیم به چت همان فرستنده می‌فرستد');
  }, 250);
}

function addVoiceChat(v, pcm, secs) {
  const chat = $('chat');
  const empty = chat.querySelector('.empty');
  if (empty) empty.remove();
  const el = document.createElement('div');
  el.className = 'bubble from-watch';
  const m = document.createElement('span');
  m.className = 'meta';
  const faSecs = String(secs.toFixed(1)).replace(/\d/g, (d) => '۰۱۲۳۴۵۶۷۸۹'[d]).replace('.', '٫');
  m.textContent = `🎙 ویس از ساعت · ${faSecs} ثانیه`;
  const audio = document.createElement('audio');
  audio.controls = true;
  audio.preload = 'metadata';
  audio.src = URL.createObjectURL(new Blob([wavFromPcm(pcm, 8000)], { type: 'audio/wav' }));
  let peak = 0, sum = 0;
  for (let i = 0; i < pcm.length; i++) {
    const a = Math.abs(pcm[i]);
    if (a > peak) peak = a;
    sum += a * a;
  }
  const rms = pcm.length ? Math.round(Math.sqrt(sum / pcm.length)) : 0;
  el.dataset.peak = String(peak);
  el.dataset.rms = String(rms);
  const info = document.createElement('div');
  info.className = 'voicemeta';
  info.dir = 'ltr';
  info.textContent = `${pcm.length} samples · 8 kHz mono · IMA ADPCM ${v.total} B · peak ${peak} rms ${rms}`;
  el.append(m, audio, info);
  chat.appendChild(el);
  while (chat.children.length > 40) chat.firstChild.remove();
  chat.scrollTop = chat.scrollHeight;
}

function addLog(kind, text) {
  const log = $('log');
  const row = document.createElement('div');
  row.className = 'lrow ' + kind;
  const t = document.createElement('span');
  t.className = 'ltime';
  t.textContent = new Date().toLocaleTimeString('en-GB', { hour12: false });
  const arrow = document.createElement('span');
  arrow.className = 'larrow';
  arrow.textContent = kind === 'w2p' ? 'ساعت ← گوشی' : kind === 'p2w' ? 'گوشی ← ساعت' : '•';
  const body = document.createElement('code');
  body.dir = 'ltr';
  const shown = text.length > 96 ? text.slice(0, 96) + '…' : text;
  body.textContent = shown;
  body.title = text;
  row.append(t, arrow, body);
  log.appendChild(row);
  while (log.children.length > 140) log.firstChild.remove();
  log.scrollTop = log.scrollHeight;
}

function utf8Chunks(text, maxBytes) {
  const chunks = [];
  let cur = '';
  let curLen = 0;
  for (const ch of text) {
    const n = enc.encode(ch).length;
    if (curLen + n > maxBytes && cur.length > 0) {
      chunks.push(cur);
      cur = '';
      curLen = 0;
    }
    cur += ch;
    curLen += n;
  }
  if (cur.length > 0) chunks.push(cur);
  return chunks;
}

// ---- any-language support: text the watch fonts cannot draw is rendered here with the browser's fonts ----
// (the Android app does the same with its own system fonts and sends these IB| frames to the watch.)
const WATCH_OK = new Set();
for (let c = 0x20; c <= 0x7e; c++) WATCH_OK.add(c);
for (const ch of 'ءآأؤإئابتثجچحخدذرزژسشصضطظعغفقکگلمنوهیةكيى،؛؟٪ـ…«»·•۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩☕☺⚡✨❤') WATCH_OK.add(ch.codePointAt(0));

function watchCanDraw(s) {
  for (const ch of s) {
    const cp = ch.codePointAt(0);
    if (WATCH_OK.has(cp)) continue;
    if (cp === 0x0a || cp === 0x0d || cp === 0x09 || cp === 0xa0) continue;
    if (cp === 0x200c || cp === 0x200d || cp === 0x200e || cp === 0x200f || cp === 0xfeff) continue;
    if ((cp >= 0x064b && cp <= 0x065f) || cp === 0x0670 || (cp >= 0x06d6 && cp <= 0x06ed)) continue;
    if (cp >= 0xfe00 && cp <= 0xfe0f) continue;
    if (cp >= 0x1f000) continue; // emoji the watch does not have are skipped, like before
    return false;
  }
  return true;
}

const IB_CHUNK = 110;
const WATCH_BMP = { w: 320, h: 120 };
const WATCH_CHIP = { w: 104, h: 28 };

function wrapPlain(g, text, maxW, maxLines) {
  const out = [];
  for (const para of text.split(/\r?\n/)) {
    const words = para.split(/\s+/).filter(Boolean);
    let line = '';
    const addWord = (word) => {
      const cand = line ? line + ' ' + word : word;
      if (g.measureText(cand).width <= maxW) {
        line = cand;
        return;
      }
      if (line) {
        out.push(line);
        line = '';
      }
      let cur = '';
      for (const ch of word) {
        if (cur && g.measureText(cur + ch).width > maxW) {
          out.push(cur);
          cur = ch;
        } else {
          cur += ch;
        }
      }
      line = cur;
    };
    for (const wd of words) addWord(wd);
    out.push(line);
  }
  if (out.length > maxLines) {
    const kept = out.slice(0, maxLines);
    let last = kept[maxLines - 1];
    while (last && g.measureText(last + '…').width > maxW) last = last.slice(0, -1);
    kept[maxLines - 1] = last + '…';
    return kept;
  }
  return out.length ? out : [''];
}

function maskCanvas(text, w, h, size, maxLines, center, gap, padX) {
  const c = document.createElement('canvas');
  c.width = w;
  c.height = h;
  const g = c.getContext('2d', { willReadFrequently: true });
  g.clearRect(0, 0, w, h);
  g.fillStyle = '#fff';
  g.font = `${size}px "Segoe UI", "Noto Sans", "Noto Sans CJK SC", Tahoma, sans-serif`;
  g.textBaseline = 'alphabetic';
  const rtl = /[\u0590-\u08FF\uFB1D-\uFEFC]/.test((text.match(/\S/) || [''])[0]);
  g.direction = rtl ? 'rtl' : 'ltr';
  const layoutW = w - padX * 2;
  const lines = wrapPlain(g, text, layoutW, maxLines);
  const lineH = size + gap;
  for (let i = 0; i < lines.length; i++) {
    const y = Math.round(size * 0.9) + i * lineH;
    if (center) {
      g.textAlign = 'center';
      g.fillText(lines[i], w / 2, y);
    } else if (rtl) {
      g.textAlign = 'right';
      g.fillText(lines[i], padX + layoutW, y);
    } else {
      g.textAlign = 'left';
      g.fillText(lines[i], padX, y);
    }
  }
  const d = g.getImageData(0, 0, w, h).data;
  const rowBytes = w >> 3;
  const bits = new Uint8Array(rowBytes * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (d[(y * w + x) * 4 + 3] >= 104) bits[y * rowBytes + (x >> 3)] |= 1 << (7 - (x & 7));
    }
  }
  return { bits, lines: lines.length };
}

function buildIbFrames(kind, slot, meta, data) {
  const total = Math.ceil(data.length / IB_CHUNK);
  const out = [];
  for (let idx = 0; idx < total; idx++) {
    const from = idx * IB_CHUNK;
    const to = Math.min(data.length, from + IB_CHUNK);
    const head = enc.encode(`IB|${kind}|${slot}|${meta}|${idx}|${total}|`);
    const f = new Uint8Array(head.length + (to - from));
    f.set(head, 0);
    f.set(data.subarray(from, to), head.length);
    out.push(f);
  }
  return out;
}

function msgImageFrames(m) {
  if (watchCanDraw(m.text)) return [];
  const r = maskCanvas(m.text, WATCH_BMP.w, WATCH_BMP.h, 20, 4, false, 6, 2);
  return buildIbFrames(0, m.id, r.lines, r.bits);
}

function chipImageFrames(slot, text) {
  if (!text || watchCanDraw(text)) return [];
  const r = maskCanvas(text, WATCH_CHIP.w, WATCH_CHIP.h, 20, 1, true, 0, 0);
  return buildIbFrames(1, slot, 0, r.bits);
}

// ---- watch UI labels for phone-rendered languages (2..9): same tables as the Android app's WatchImg.kt ----
const LB_CHUNK = 96;
const LB_MAX = 640;
const LB_H = [30, 30, 30, 30, 23, 23, 30, 30, 30, 30, 23, 30, 30, 30, 30, 30, 23, 23, 36, 23, 30, 23, 36, 23, 30, 23, 23, 23, 23, 23, 23];
const LB_MAXW = [176, 130, 300, 300, 320, 242, 326, 326, 326, 326, 320, 310, 110, 74, 110, 80, 320, 78, 260, 320, 300, 320, 260, 280, 120, 66, 66, 300, 300, 200, 200];
const LB_FONT = '"Segoe UI", "Noto Sans", "Noto Sans CJK SC", "Noto Sans Devanagari", "Noto Naskh Arabic", Tahoma, sans-serif';

function buildLbFrames(id, w, h, data) {
  const total = Math.ceil(data.length / LB_CHUNK);
  const out = [];
  for (let idx = 0; idx < total; idx++) {
    const from = idx * LB_CHUNK;
    const to = Math.min(data.length, from + LB_CHUNK);
    const head = enc.encode(`LB|${id}|${w}|${h}|${idx}|${total}|`);
    const f = new Uint8Array(head.length + (to - from));
    f.set(head, 0);
    f.set(data.subarray(from, to), head.length);
    out.push(f);
  }
  return out;
}

function labelFrames(lang, id) {
  const info = WRLANGS[lang];
  if (!info || id < 0 || id >= info.labels.length) return [];
  const text = info.labels[id];
  const h = LB_H[id];
  const capPx = Math.min(255, Math.floor(LB_MAX / h) * 8);
  const maxW = Math.min(LB_MAXW[id], capPx);
  const bold = h !== 30;
  const weight = bold ? '700' : '500';
  let size = h === 36 ? 25 : h === 30 ? 20 : 15;
  const c = document.createElement('canvas');
  const g = c.getContext('2d', { willReadFrequently: true });
  let w = maxW;
  while (true) {
    g.font = `${weight} ${size}px ${LB_FONT}`;
    w = Math.min(maxW, Math.ceil(g.measureText(text).width) + 2);
    if (w < maxW || size <= 11) break;
    size -= 1;
  }
  w = Math.max(1, w);
  c.width = w;
  c.height = h;
  g.clearRect(0, 0, w, h);
  g.fillStyle = '#fff';
  g.font = `${weight} ${size}px ${LB_FONT}`;
  g.textAlign = 'center';
  g.textBaseline = 'middle';
  g.direction = info.rtl ? 'rtl' : 'ltr';
  let shown = text;
  if (g.measureText(text).width > w) {
    while (shown.length > 1 && g.measureText(shown + '…').width > w) shown = shown.slice(0, -1);
    shown += '…';
  }
  g.fillText(shown, w / 2, h / 2 + (h === 36 ? 1 : 0));
  const d = g.getImageData(0, 0, w, h).data;
  const rowBytes = (w + 7) >> 3;
  const bits = new Uint8Array(rowBytes * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (d[(y * w + x) * 4 + 3] >= 104) bits[y * rowBytes + (x >> 3)] |= 1 << (7 - (x & 7));
    }
  }
  return buildLbFrames(id, w, h, bits);
}

// Splits the message into at most six `M|id|idx|total|...` frames, each <= 128 bytes.
function buildMsgFrames(m) {
  const app = m.app.replace(/[|\r\n]/g, ' ').slice(0, 16);
  const sender = m.sender.replace(/[|\r\n]/g, ' ').slice(0, 24);
  for (let guess = 1; guess <= 6; guess++) {
    const p0 = enc.encode(`M|${m.id}|0|${guess}|${app}|${sender}|`).length;
    const pn = enc.encode(`M|${m.id}|${guess - 1}|${guess}|`).length;
    const cap = Math.min(128 - p0, 128 - pn);
    if (cap < 8) continue;
    const chunks = utf8Chunks(m.text, cap);
    if (chunks.length !== guess) continue;
    const out = chunks.map((c, i) =>
      enc.encode(i === 0 ? `M|${m.id}|0|${guess}|${app}|${sender}|${c}` : `M|${m.id}|${i}|${guess}|${c}`),
    );
    if (out.every((f) => f.length <= 128)) return out;
  }
  return null;
}

function pushToWatch(text, logIt = true) {
  const ok = pushFrame(RX_OFF, RX_TAIL, RX_HEAD, enc.encode(text));
  if (ok && logIt) addLog('p2w', text);
  return ok;
}

function pushSettings() {
  if (!connected) return;
  pushToWatch(`SET|${phoneTheme}|${phoneVib ? 1 : 0}`);
  const info = WRLANGS[phoneLang];
  pushToWatch(`LANG|${phoneLang}`);
  for (let i = 0; i < 6; i++) {
    const text = info.quick[i];
    pushToWatch(`Q|${info.code}|${i}|${text}`);
    const chip = chipImageFrames(i, text);
    for (const f of chip) pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
    if (chip.length) addLog('p2w', `IB|... ${chip.length} فریم تصویر برای پاسخ سریع ${i}`);
  }
}

function setLang(idx) {
  if (!Number.isInteger(idx) || idx < 0 || idx >= WRLANGS.length) return;
  phoneLang = idx;
  const sel = $('langSel');
  if (sel) sel.value = String(idx);
  pushSettings();
}

function setTheme(i) {
  phoneTheme = i;
  document.querySelectorAll("#themeRow button").forEach((b, k) => b.classList.toggle("on", k === i));
  pushSettings();
}

function setVib(on) {
  phoneVib = !!on;
  const t = $("vibToggle");
  if (t) t.checked = phoneVib;
  pushSettings();
}

const imgCache = new Map();

function deliverMessage(m) {
  const framesOut = buildMsgFrames(m);
  if (!framesOut) return false;
  for (const f of framesOut) {
    pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
    addLog('p2w', dec.decode(f));
  }
  const extra = msgImageFrames(m);
  if (extra.length) {
    imgCache.set(m.id, extra);
    if (imgCache.size > 16) imgCache.delete(imgCache.keys().next().value);
    for (const f of extra) pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
    addLog('p2w', `IB|... ${extra.length} فریم تصویر متن (هر زبان) برای پیام ${m.id}`);
  }
  return true;
}

function phoneSendMessage(sender, app, text) {
  text = (text || '').trim();
  sender = (sender || '').trim().slice(0, 24) || 'ناشناس';
  app = (app || '').trim().slice(0, 16) || 'sms';
  if (!text) {
    addLog('sys', 'متن پیام خالی است');
    return false;
  }
  if (enc.encode(text).length > MAX_TEXT_BYTES) {
    addLog('sys', 'متن بلندتر از ۶۰۰ بایت است');
    return false;
  }
  msgSeq = (msgSeq % 255) + 1;
  const m = { id: msgSeq, sender, app, text };
  if (buildMsgFrames(m) === null) {
    addLog('sys', 'پیام در شش فریم جا نشد؛ کمی کوتاه‌تر بنویسید');
    return false;
  }
  pendingMsg = m;
  addChat('phone', text, `${sender} · ${app}`);
  if (!connected) {
    addLog('sys', 'گوشی قطع است؛ پیام بعد از وصل‌شدن تحویل می‌شود');
    return true;
  }
  deliverMessage(m);
  return true;
}

function onWatchFrame(text) {
  addLog('w2p', text);
  if (text === 'PING') {
    if (connected) pushToWatch('PONG');
    return;
  }
  if (text === 'CMD:SYNC') {
    pushSettings();
    if (connected && pendingMsg) deliverMessage(pendingMsg);
    return;
  }
  if (text.startsWith('CMD:BITMAP:')) {
    const id = Number(text.slice(11));
    const extra = imgCache.get(id);
    if (connected && extra) {
      for (const f of extra) pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
      addLog('p2w', `IB|... ${extra.length} فریم تصویر دوباره برای پیام ${id}`);
    }
    return;
  }
  if (text.startsWith('CMD:LBL:')) {
    const id = Number(text.slice(8));
    if (connected && phoneLang >= 2 && Number.isInteger(id) && id >= 0 && id < 31) {
      const fs = labelFrames(phoneLang, id);
      for (const f of fs) pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
      addLog('p2w', `LB|... ${fs.length} فریم برچسب ${id} (${WRLANGS[phoneLang].code})`);
    }
    return;
  }
  if (text.startsWith('CMD:VN:')) {
    const p = text.slice(7).split(':');
    const id = Number(p[0]), total = Number(p[1]), ms = Number(p[2]);
    if (!Number.isInteger(id) || !Number.isInteger(total) || total <= 0 || total > 200000) return;
    vn = { id, total, ms: ms || 0, parts: [], got: 0, nextSeq: 0 };
    addLog('sys', `شروع ویس: ${total} بایت ADPCM، ${ms} میلی‌ثانیه`);
    return;
  }
  if (text.startsWith('CMD:REPLY:')) {
    const rest = text.slice('CMD:REPLY:'.length);
    const p1 = rest.indexOf(':');
    const p2 = rest.indexOf(':', p1 + 1);
    const p3 = rest.indexOf(':', p2 + 1);
    if (p1 < 0 || p2 < 0 || p3 < 0) return;
    const id = Number(rest.slice(0, p1));
    const idx = Number(rest.slice(p1 + 1, p2));
    const total = Number(rest.slice(p2 + 1, p3));
    const chunk = rest.slice(p3 + 1);
    if (!Number.isInteger(id) || !Number.isInteger(idx) || !Number.isInteger(total) || total < 1 || total > 99) return;
    let e = replyRx.get(id);
    if (!e) {
      e = { total, parts: new Array(total).fill(null), got: 0 };
      replyRx.set(id, e);
    }
    if (idx >= 0 && idx < e.total && e.parts[idx] === null) {
      e.parts[idx] = chunk;
      e.got++;
    }
    if (e.got === e.total) {
      replyRx.delete(id);
      const fullText = e.parts.join('');
      addChat('watch', fullText, 'پاسخ از ساعت');
      setTimeout(() => {
        pushToWatch(`SENT|${id}|${connected ? 1 : 0}`);
      }, 450);
    }
  }
}

function pump() {
  let frame;
  while ((frame = popFrame(TX_OFF, TX_HEAD, TX_TAIL))) {
    if (frame[0] === 0xA5) onVoiceFrame(frame);
    else onWatchFrame(dec.decode(frame));
  }
}

// ---------- worker messages ----------

function onWorkerMessage(e) {
  const m = e.data;
  switch (m.type) {
    case 'frame':
      img.data.set(new Uint8ClampedArray(m.rgba));
      ctx.putImageData(img, 0, 0);
      frames++;
      break;
    case 'ready':
      ready = true;
      // A first sample message so the watch has something to show.
      setTimeout(() => {
        if (ready && !exited && !pendingMsg) {
          phoneSendMessage('سارا', 'whatsapp', 'سلام! رسیدی خونه؟ اگه می‌تونی یه زنگ به من بزن، منتظرم.');
        }
      }, 700);
      break;
    case 'exit':
      exited = true;
      paused = false;
      showOverlay('برنامه بسته شد', 'تک‌دکمهٔ تاج مثل ساعت واقعی برنامه را بست (کد خروج ' + m.code + ').', 'اجرای دوباره', () => location.reload());
      break;
    case 'vibrate': {
      const bar = $('buzzBar');
      bar.style.width = Math.min(100, m.duty / 10) + '%';
      break;
    }
    case 'saved':
      addLog('sys', 'ذخیرهٔ تنظیمات ساعت: ' + m.hex);
      break;
    case 'panic':
      showOverlay('توقف برنامه', 'برنامه panic کرد؛ جزئیات در کنسول مرورگر است.', 'اجرای دوباره', () => location.reload());
      break;
    case 'error':
      showOverlay('خطا در بارگذاری برنامه', m.message, 'تلاش دوباره', () => location.reload());
      break;
  }
}

// ---------- UI wiring ----------

function sendFromForm() {
  const ok = phoneSendMessage($('senderInput').value, $('appInput').value, $('msgText').value);
  if (ok) {
    $('msgText').value = '';
    updateCount();
  }
}

function wireUi() {
  screenEl.addEventListener('pointerdown', (e) => {
    if (paused || exited) return;
    const r = screenEl.getBoundingClientRect();
    const x = Math.round(((e.clientX - r.left) / r.width) * W);
    const y = Math.round(((e.clientY - r.top) / r.height) * H);
    if ((x - W / 2) ** 2 + (y - H / 2) ** 2 > (W / 2) ** 2) return;
    tap(x, y);
  });

  // Mouse wheel over the crown rotates it (up = +1, down = -1). Everywhere else on the
  // page the wheel is left alone, so the page scrolls normally.
  let acc = 0;
  let lastAt = 0;
  $('crown').addEventListener(
    'wheel',
    (e) => {
      e.preventDefault();
      if (paused || exited) return;
      acc = Math.max(-200, Math.min(200, acc + e.deltaY));
      const steps = Math.trunc(acc / 40);
      if (steps === 0) return;
      const now = performance.now();
      if (now - lastAt < 30) return;
      lastAt = now;
      acc -= steps * 40;
      const dir = steps < 0 ? 1 : -1;
      const count = Math.min(Math.abs(steps), 3);
      for (let i = 0; i < count; i++) crown(dir);
    },
    { passive: false },
  );

  $('crownUp').addEventListener('click', () => crown(1));
  $('crownDown').addEventListener('click', () => crown(-1));
  $('btnBack').addEventListener('click', () => pressButton());
  $('crown').addEventListener('click', () => pressButton());
  $('btnPause').addEventListener('click', () => (paused ? resumeScreen() : pauseScreen()));

  $('overlayBtn').addEventListener('click', (e) => {
    e.stopPropagation();
    const a = overlayAction;
    if (a) a();
  });
  $('overlay').addEventListener('click', (e) => {
    if (e.target === $('overlay') && overlayAction) overlayAction();
  });

  $('connToggle').addEventListener('change', (e) => setConnected(e.target.checked));

  const themeRow = $('themeRow');
  if (themeRow) {
    for (let i = 0; i < 6; i++) {
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'swatch' + (i === 0 ? ' on' : '');
      b.title = 'پوستهٔ ' + (i + 1);
      b.addEventListener('click', () => setTheme(i));
      themeRow.appendChild(b);
    }
  }
  $('vibToggle')?.addEventListener('change', (e) => setVib(e.target.checked));

  const langSel = $('langSel');
  if (langSel) {
    WRLANGS.forEach((l, i) => {
      const o = document.createElement('option');
      o.value = String(i);
      o.textContent = l.native;
      langSel.appendChild(o);
    });
    langSel.value = String(phoneLang);
    langSel.addEventListener('change', () => setLang(Number(langSel.value)));
  }

  const preset = $('preset');
  for (let i = 0; i < PRESETS.length; i++) {
    const o = document.createElement('option');
    o.value = String(i);
    o.textContent = PRESETS[i].label;
    preset.appendChild(o);
  }
  preset.addEventListener('change', () => {
    const p = PRESETS[Number(preset.value)];
    if (!p) return;
    $('appInput').value = p.app;
    $('senderInput').value = p.sender;
    $('msgText').value = p.text;
    updateCount();
    sendFromForm();
    preset.value = '';
  });

  $('sendBtn').addEventListener('click', sendFromForm);
  $('msgText').addEventListener('input', updateCount);
  $('msgText').addEventListener('keydown', (e) => {
    if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) sendFromForm();
  });
  updateCount();
}

function boot() {
  if (typeof SharedArrayBuffer === 'undefined') {
    showOverlay('اجرا نشد', 'این صفحه به SharedArrayBuffer نیاز دارد؛ آن را مستقیم در یک تب کروم باز کنید: http://127.0.0.1:8149/', 'تلاش دوباره', () => location.reload());
    return;
  }
  sab = new SharedArrayBuffer(SAB_SIZE);
  I32 = new Int32Array(sab);
  U8 = new Uint8Array(sab);
  Atomics.store(I32, FLAGS, 1); // phone connected
  wireUi();
  setInterval(pump, 20);

  worker = new Worker('worker.js');
  worker.onmessage = onWorkerMessage;
  worker.onerror = (e) => showOverlay('خطا در پیش‌نمایش', e.message || 'خطای worker', 'تلاش دوباره', () => location.reload());
  worker.postMessage({ type: 'init', sab, wasmUrl: 'wp2_preview.wasm' });
}

// Small hook for debugging from the console.
window.wp2demo = {
  tap,
  crown,
  pressButton,
  pauseScreen,
  resumeScreen,
  setConnected,
  phoneSendMessage,
  pushSettings,
  setTheme,
  setVib,
  setLang,
  setQuick: (i, text) => {
    const info = WRLANGS[phoneLang];
    pushToWatch(`Q|${info.code}|${i}|${text}`);
    const chip = chipImageFrames(i, text);
    for (const f of chip) pushFrame(RX_OFF, RX_TAIL, RX_HEAD, f);
    if (chip.length) addLog('p2w', `IB|... ${chip.length} فریم تصویر برای پاسخ سریع ${i}`);
  },
  pushPhone: (t) => pushToWatch(t),
  pushEvent,
  state: () => ({ connected, paused, exited, ready, frames, lang: phoneLang }),
};

boot();
