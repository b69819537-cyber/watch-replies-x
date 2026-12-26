//! Preview-only stand-in for the official `cmf-wp2-app` SDK.
//!
//! The app code (`src/main.rs`) is compiled unchanged for `wasm32-unknown-unknown` with
//! `--cfg wp2_sim`. Only the handful of SDK items the app uses are provided here:
//!
//! * a 466x466 RGB565 framebuffer (`rect`, `show`),
//! * an event queue (`event`) that blocks in JavaScript `Atomics.wait`,
//! * the phone link (`send`, `recv`), vibration (`vibrate`) and the clock (`now`),
//! * the microphone (`mic`), IMA ADPCM (`adpcm`, the real SDK file) and the app's own files (`file_*`).
//!
//! Every call is forwarded to the preview worker in `www/worker.js` through `host_*` imports.
//! Signatures match the real SDK so the app itself does not know it is not on a watch.
#![no_std]

use core::ptr;

pub mod adpcm;
pub mod mic;

/// Longest message in either direction (same as the real SDK).
pub const MSG_MAX: usize = 128;
/// Longest file name (same as the real SDK).
pub const FILE_NAME_MAX: usize = 20;
/// Most bytes one `file_write` takes (same as the real SDK).
pub const FILE_CHUNK: usize = 2022;

pub const TOUCH_DOWN: u8 = 1;
pub const TOUCH_UP: u8 = 2;
pub const CROWN: u8 = 3;
pub const BUTTON: u8 = 4;
pub const PAUSE: u8 = 5;
pub const RESUME: u8 = 6;
pub const MESSAGE: u8 = 7;

pub const W: usize = 466;
pub const H: usize = 466;
const NPX: usize = W * H;

static mut FB: [u16; NPX] = [0; NPX];
static mut MOTOR: (u16, u16) = (0, 0);

#[link(wasm_import_module = "env")]
unsafe extern "C" {
    fn host_now() -> u32;
    fn host_present(now_ms: u32);
    fn host_event(timeout_ms: u32, out: *mut u32) -> i32;
    fn host_vibrate(duty_permille: u16, freq_hz: u16);
    fn host_send(ptr: *const u8, len: usize) -> i32;
    fn host_recv(ptr: *mut u8, cap: usize) -> i32;
    fn host_mic_open() -> i32;
    fn host_mic_read(ptr: *mut u8, len: usize) -> i32;
    fn host_mic_close() -> i32;
    fn host_file_write(name: *const u8, name_len: usize, data: *const u8, data_len: usize, append: i32) -> i32;
    fn host_file_read(name: *const u8, name_len: usize, skip: u32, buf: *mut u8, cap: usize) -> i32;
    fn host_file_delete(name: *const u8, name_len: usize) -> i32;
    fn host_load(buf: *mut u8, cap: usize) -> i32;
    fn host_save(data: *const u8, len: usize) -> i32;
    fn host_time(out: *mut Time) -> i32;
    fn host_panic() -> !;
}

#[panic_handler]
fn panic(_info: &core::panic::PanicInfo) -> ! {
    unsafe { host_panic() }
}

/// Address of the RGB565 framebuffer, read by the worker after every `show()`.
///
/// # Safety
/// The caller must not write through the returned pointer while the app is running.
#[unsafe(no_mangle)]
pub extern "C" fn wp2_preview_fb() -> *const u16 {
    &raw const FB as *const u16
}

/// Same layout as the SDK's `Event`.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Event {
    pub kind: u8,
    pub _pad: u8,
    pub x: i16,
    pub y: i16,
    pub delta: i16,
}

/// Local wall-clock time, same layout as the SDK's `Time` (10 bytes here; only the fields the app reads).
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Time {
    pub year: u16,
    pub month: u8,
    pub day: u8,
    pub hour: u8,
    pub minute: u8,
    pub second: u8,
    pub weekday: u8,
    pub _pad: u8,
    pub utc_offset_min: i16,
}

/// Handle passed to `main(api: &'static Api)`; all state lives in JavaScript.
pub struct Api {
    _private: (),
}

impl Api {
    pub const fn new() -> Api {
        Api { _private: () }
    }

    /// Fills a rectangle of the framebuffer (RGB565), clipped to 466x466.
    pub fn rect(&self, x: i16, y: i16, w: u16, h: u16, rgb565: u16) {
        let x = x as i32;
        let y = y as i32;
        let x0 = x.clamp(0, W as i32);
        let y0 = y.clamp(0, H as i32);
        let x1 = (x.saturating_add(w as i32)).clamp(0, W as i32);
        let y1 = (y.saturating_add(h as i32)).clamp(0, H as i32);
        if x1 <= x0 || y1 <= y0 {
            return;
        }
        // SAFETY: the app is single-threaded and only this module writes the framebuffer.
        let fb = unsafe { &mut *ptr::addr_of_mut!(FB) };
        for yy in y0 as usize..y1 as usize {
            fb[yy * W + x0 as usize..yy * W + x1 as usize].fill(rgb565);
        }
    }

    /// Hands the current framebuffer to the page.
    pub fn show(&self) {
        unsafe { host_present(host_now()) };
    }

    /// Waits up to `timeout_ms` for touch / crown / button / pause / resume input.
    pub fn event(&self, timeout_ms: u32) -> Option<Event> {
        let mut raw = [0u32; 4];
        if unsafe { host_event(timeout_ms, raw.as_mut_ptr()) } == 0 {
            return None;
        }
        Some(Event {
            kind: raw[0] as u8,
            _pad: 0,
            x: raw[1] as i16,
            y: raw[2] as i16,
            delta: raw[3] as i16,
        })
    }

    /// `duty_permille` 0..=1000, `freq_hz` 1..=20000; returns 0 or -1 when out of range.
    pub fn vibrate(&self, duty_permille: u16, freq_hz: u16) -> i32 {
        if duty_permille > 1000 || freq_hz == 0 || freq_hz > 20_000 {
            return -1;
        }
        // SAFETY: single-threaded app.
        unsafe { *ptr::addr_of_mut!(MOTOR) = (duty_permille, freq_hz) };
        unsafe { host_vibrate(duty_permille, freq_hz) };
        0
    }

    /// Milliseconds since the page loaded.
    pub fn now(&self) -> u32 {
        unsafe { host_now() }
    }

    /// Sends one frame to the simulated phone: 0 on success, -1 bad length, -107 no phone.
    pub fn send(&self, data: &[u8]) -> i32 {
        if data.is_empty() || data.len() > MSG_MAX {
            return -1;
        }
        unsafe { host_send(data.as_ptr(), data.len()) }
    }

    /// Takes the oldest frame from the simulated phone, `None` when there is none.
    pub fn recv<'a>(&self, buf: &'a mut [u8]) -> Option<&'a [u8]> {
        let n = unsafe { host_recv(buf.as_mut_ptr(), buf.len()) };
        (n > 0).then(|| &buf[..n as usize])
    }

    /// No-op in the preview: the app handles the crown press itself.
    pub fn own_back(&self, _on: bool) {}

    /// The app's stored settings blob: its length, 0 when nothing is stored.
    pub fn load(&self, buf: &mut [u8]) -> i32 {
        unsafe { host_load(buf.as_mut_ptr(), buf.len()) }
    }

    /// Replaces the stored settings blob; 0 on success.
    pub fn save(&self, data: &[u8]) -> i32 {
        unsafe { host_save(data.as_ptr(), data.len()) }
    }

    /// Local time for the clock on the main screen.
    pub fn time(&self) -> Option<Time> {
        let mut t = Time::default();
        (unsafe { host_time(&mut t) } == 0).then_some(t)
    }

    /// Opens the simulated microphone: 0, or a negative error.
    pub fn mic_open(&self) -> i32 {
        unsafe { host_mic_open() }
    }

    /// Takes recorded PCM bytes into `pcm`: bytes taken, or -12 when the mic is not open.
    pub fn mic_read(&self, pcm: &mut [u8]) -> i32 {
        unsafe { host_mic_read(pcm.as_mut_ptr(), pcm.len()) }
    }

    /// Closes the simulated microphone.
    pub fn mic_close(&self) -> i32 {
        unsafe { host_mic_close() }
    }

    /// Writes the app's own file `name` (replacing it, or appending): bytes written or a negative error.
    pub fn file_write(&self, name: &str, data: &[u8], append: bool) -> i32 {
        if name.is_empty() || name.len() > FILE_NAME_MAX || data.len() > FILE_CHUNK {
            return -22;
        }
        unsafe { host_file_write(name.as_ptr(), name.len(), data.as_ptr(), data.len(), append as i32) }
    }

    /// Reads the app's own file `name` from byte `skip` into `buf`: bytes read or a negative error.
    pub fn file_read(&self, name: &str, skip: usize, buf: &mut [u8]) -> i32 {
        if name.is_empty() || name.len() > FILE_NAME_MAX {
            return -22;
        }
        unsafe { host_file_read(name.as_ptr(), name.len(), skip as u32, buf.as_mut_ptr(), buf.len()) }
    }

    /// Deletes the app's own file `name`: 0 (or a negative error).
    pub fn file_delete(&self, name: &str) -> i32 {
        if name.is_empty() || name.len() > FILE_NAME_MAX {
            return -22;
        }
        unsafe { host_file_delete(name.as_ptr(), name.len()) }
    }
}

/// Replaces the SDK entry point: exports `wp2_preview_run()` for the worker.
#[macro_export]
macro_rules! entry {
    ($main:path) => {
        #[unsafe(no_mangle)]
        pub extern "C" fn wp2_preview_run() -> i32 {
            static PREVIEW_API: $crate::Api = $crate::Api::new();
            $main(&PREVIEW_API)
        }
    };
}

/// The preview has no icon descriptor.
#[macro_export]
macro_rules! app_icon {
    () => {};
}
