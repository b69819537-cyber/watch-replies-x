// Runs the real app (wp2_preview.wasm) inside this worker.
//
// The app's event loop blocks in api.event()/api.recv(); the mock SDK forwards those
// calls here, and this file blocks in Atomics.wait on shared memory, so the page can
// feed touch / crown / button events and phone frames at any time.
//
// Shared memory (20 KB, Int32 view):
//   0 EV_TAIL   1 EV_HEAD   (event ring: 64 slots x 4 ints at byte 256)
//   2 RX_TAIL   3 RX_HEAD   (phone -> watch frames: 8 KB ring at byte 2048)
//   4 TX_TAIL   5 TX_HEAD   (watch -> phone frames: 8 KB ring at byte 12288)
//   6 FLAGS     (bit 0: phone connected)
//   7 WAKE      (futex word for Atomics.wait / notify)
// Rings hold frames as [u16 little-endian length][payload] and use monotonic byte counters.

const EV_TAIL = 0, EV_HEAD = 1, RX_TAIL = 2, RX_HEAD = 3, TX_TAIL = 4, TX_HEAD = 5, FLAGS = 6, WAKE = 7;
const EV_SLOTS = 64, EV_I32 = 64; // byte 256 / 4
const RX_OFF = 2048, TX_OFF = 12288, RING = 8192;
const NPX = 466 * 466;
const T0 = performance.now();
const txt = new TextDecoder('utf-8');

let memory = null;
let fbPtr = 0;
let I32 = null;
let U8 = null;
let rgba = null;

function ringWrite(off, counter, bytes) {
  const start = counter % RING;
  const first = Math.min(bytes.length, RING - start);
  U8.set(bytes.subarray(0, first), off + start);
  if (first < bytes.length) U8.set(bytes.subarray(first), off);
}

function pushFrame(off, tailIdx, headIdx, payload) {
  const len = payload.length;
  if (len === 0 || len > RING - 2) return false;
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

function popFrame(off, headIdx, tailIdx, cap) {
  const head = Atomics.load(I32, headIdx);
  const tail = Atomics.load(I32, tailIdx);
  if (tail - head < 2) return null;
  const len = U8[off + (head % RING)] | (U8[off + ((head + 1) % RING)] << 8);
  if (tail - head < 2 + len) return null;
  const out = len <= cap ? new Uint8Array(len) : null;
  for (let i = 0; i < len; i++) {
    if (out) out[i] = U8[off + ((head + 2 + i) % RING)];
  }
  Atomics.store(I32, headIdx, head + 2 + len);
  return out;
}

// ---------- imports called by the mock SDK ----------

function host_now() {
  return (performance.now() - T0) >>> 0;
}

function host_present() {
  const fb = new Uint16Array(memory.buffer, fbPtr, NPX);
  const out = rgba;
  for (let i = 0, j = 0; i < NPX; i++, j += 4) {
    const c = fb[i];
    out[j] = (((c >> 11) & 31) * 255 + 15) / 31;
    out[j + 1] = (((c >> 5) & 63) * 255 + 31) / 63;
    out[j + 2] = ((c & 31) * 255 + 15) / 31;
    out[j + 3] = 255;
  }
  const buf = out.buffer;
  rgba = new Uint8ClampedArray(NPX * 4);
  self.postMessage({ type: 'frame', rgba: buf }, [buf]);
}

function host_event(timeout, outPtr) {
  const out = new Uint32Array(memory.buffer, outPtr, 4);
  const infinite = timeout >= 0x80000000;
  const deadline = performance.now() + timeout;
  for (;;) {
    const head = Atomics.load(I32, EV_HEAD);
    const tail = Atomics.load(I32, EV_TAIL);
    if (tail - head > 0) {
      const slot = EV_I32 + (head % EV_SLOTS) * 4;
      out[0] = I32[slot];
      out[1] = I32[slot + 1];
      out[2] = I32[slot + 2];
      out[3] = I32[slot + 3];
      Atomics.store(I32, EV_HEAD, head + 1);
      return 1;
    }
    // Phone frames are waiting: return "no event" so the app drains api.recv().
    if (Atomics.load(I32, RX_TAIL) !== Atomics.load(I32, RX_HEAD)) return 0;
    if (timeout === 0) return 0;
    let remain;
    if (infinite) {
      remain = 1000;
    } else {
      remain = deadline - performance.now();
      if (remain <= 0) return 0;
      if (remain > 1000) remain = 1000;
    }
    const wake = Atomics.load(I32, WAKE);
    Atomics.wait(I32, WAKE, wake, Math.max(1, remain));
  }
}

function host_vibrate(duty, hz) {
  self.postMessage({ type: 'vibrate', duty, hz });
}

function host_send(ptr, len) {
  if (len === 0 || len > 128) return -1;
  if ((Atomics.load(I32, FLAGS) & 1) === 0) return -107;
  const payload = new Uint8Array(memory.buffer, ptr, len).slice();
  return pushFrame(TX_OFF, TX_TAIL, TX_HEAD, payload) ? 0 : -11;
}

function host_recv(ptr, cap) {
  const frame = popFrame(RX_OFF, RX_HEAD, RX_TAIL, cap);
  if (!frame) return 0;
  new Uint8Array(memory.buffer, ptr, frame.length).set(frame);
  return frame.length;
}

function host_panic() {
  self.postMessage({ type: 'panic' });
  throw new Error('wasm panic');
}

// ---------- simulated microphone and app files ----------

// 16 kHz mono PCM "speech": syllables of a humming voice with short pauses, so the SDK's
// mic::Voice (400 ms measuring, channel pick, AGC, 8 kHz downmix) gets realistic samples.
let mic = null;

function host_mic_open() {
  mic = { openAt: performance.now(), produced: 0 };
  return 0;
}

function host_mic_read(ptr, len) {
  if (!mic) return -12;
  const want = len >> 1; // samples
  const due = Math.floor(((performance.now() - mic.openAt) / 1000) * 16000);
  const backlog = due - mic.produced;
  if (backlog <= 0) return 0;
  if (backlog > 4096) mic.produced = due - want; // drop a long backlog (app was busy)
  const n = Math.min(due - mic.produced, want);
  const view = new Int16Array(memory.buffer, ptr, n);
  for (let i = 0; i < n; i++) {
    const s = mic.produced + i;
    const t = s / 16000;
    const syl = t * 3.0;
    const k = Math.floor(syl);
    const ph = syl - k;
    const env = ph < 0.75 ? Math.sin((Math.PI * ph) / 0.75) : 0;
    const f0 = 165 + 25 * Math.sin(k * 1.9) + 8 * Math.sin(k * 0.7);
    let v = 0;
    if (env > 0) {
      const a = 2 * Math.PI * f0 * t;
      v = (Math.sin(a) * 0.55 + Math.sin(2 * a) * 0.25 + Math.sin(3 * a) * 0.12 + Math.sin(4 * a) * 0.06) * env * 9000;
    }
    view[i] = Math.max(-32768, Math.min(32767, Math.round(v)));
  }
  mic.produced += n;
  return n * 2;
}

function host_mic_close() {
  mic = null;
  return 0;
}

// The app's own NAND: name -> Uint8Array.
const files = new Map();

function fileName(ptr, len) {
  return txt.decode(new Uint8Array(memory.buffer, ptr, len));
}

function host_file_write(namePtr, nameLen, dataPtr, dataLen, append) {
  const name = fileName(namePtr, nameLen);
  if (name.length === 0 || name.length > 20 || dataLen > 2022) return -22;
  const data = new Uint8Array(memory.buffer, dataPtr, dataLen).slice();
  if (append && files.has(name)) {
    const old = files.get(name);
    const out = new Uint8Array(old.length + data.length);
    out.set(old);
    out.set(data, old.length);
    files.set(name, out);
  } else {
    files.set(name, data);
  }
  return data.length;
}

function host_file_read(namePtr, nameLen, skip, bufPtr, cap) {
  const name = fileName(namePtr, nameLen);
  const f = files.get(name);
  if (!f) return -2;
  if (skip >= f.length) return 0;
  const n = Math.min(cap, f.length - skip);
  new Uint8Array(memory.buffer, bufPtr, n).set(f.subarray(skip, skip + n));
  return n;
}

function host_file_delete(namePtr, nameLen) {
  files.delete(fileName(namePtr, nameLen));
  return 0;
}

// ---------- the app's settings blob (Api::save / Api::load) and the watch clock (Api::time) ----------
let savedBlob = new Uint8Array(0);

function host_load(ptr, cap) {
  const n = Math.min(cap, savedBlob.length);
  if (n > 0) new Uint8Array(memory.buffer, ptr, n).set(savedBlob.subarray(0, n));
  return n;
}

function host_save(ptr, len) {
  if (len > 4096) return -1;
  savedBlob = new Uint8Array(memory.buffer, ptr, len).slice();
  self.postMessage({ type: 'saved', hex: Array.from(savedBlob, (b) => b.toString(16).padStart(2, '0')).join(' ') });
  return 0;
}

function host_time(outPtr) {
  const d = new Date();
  const dv = new DataView(memory.buffer, outPtr, 11);
  dv.setUint16(0, d.getFullYear(), true);
  dv.setUint8(2, d.getMonth() + 1);
  dv.setUint8(3, d.getDate());
  dv.setUint8(4, d.getHours());
  dv.setUint8(5, d.getMinutes());
  dv.setUint8(6, d.getSeconds());
  dv.setUint8(7, d.getDay());
  dv.setUint8(8, 0);
  dv.setInt16(9, -d.getTimezoneOffset());
  return 0;
}

// ---------- boot ----------

self.onmessage = async (ev) => {
  const msg = ev.data;
  if (!msg || msg.type !== 'init') return;
  try {
    I32 = new Int32Array(msg.sab);
    U8 = new Uint8Array(msg.sab);
    const bytes = new Uint8Array(await (await fetch(msg.wasmUrl)).arrayBuffer());
    const imports = {
      env: {
        host_now, host_present, host_event, host_vibrate, host_send, host_recv,
        host_mic_open, host_mic_read, host_mic_close, host_file_write, host_file_read, host_file_delete,
        host_load, host_save, host_time,
        host_panic,
      },
    };
    const { instance } = await WebAssembly.instantiate(bytes, imports);
    const ex = instance.exports;
    memory = ex.memory;
    fbPtr = ex.wp2_preview_fb();
    rgba = new Uint8ClampedArray(NPX * 4);
    self.postMessage({ type: 'ready' });
    const code = ex.wp2_preview_run();
    self.postMessage({ type: 'exit', code });
  } catch (err) {
    self.postMessage({ type: 'error', message: String((err && err.stack) || err) });
  }
};
