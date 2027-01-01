//! Ivy Bridge sprite plane: the display hardware converts a YUV 4:2:2 picture to RGB
//! and scales it. A ten second test plays a generated animation.
use core::ptr::{addr_of_mut, read_volatile, write_volatile};
use core::sync::atomic::{AtomicBool, AtomicU32, Ordering::Relaxed};

const W: usize = 320;
const H: usize = 180;
const LEN: usize = W * H * 2;
const STEP: usize = (LEN + 4095) & !4095;
/// GPU address of the two picture buffers.
const AT: u32 = 120 << 20;

#[repr(C, align(4096))]
struct Pictures([u8; STEP * 2]);
static mut PICTURES: Pictures = Pictures([0; STEP * 2]);

static MMIO: AtomicU32 = AtomicU32::new(0);
static PIPE: AtomicU32 = AtomicU32::new(0);
static SCREEN: AtomicU32 = AtomicU32::new(0);
static REQUEST: AtomicBool = AtomicBool::new(false);
static PLAYING: AtomicBool = AtomicBool::new(false);
static RESULT: AtomicU32 = AtomicU32::new(0);
static mut STARTED: u32 = 0;
static mut LAST: u32 = 0;
static mut FRAME: u32 = 0;
static mut MARKS: [u32; 3] = [0; 3];

unsafe fn rd(r: u32) -> u32 { unsafe { read_volatile((MMIO.load(Relaxed) + r) as *const u32) } }
unsafe fn wr(r: u32, v: u32) { unsafe { write_volatile((MMIO.load(Relaxed) + r) as *mut u32, v) } }
fn reg(r: u32) -> u32 { r + PIPE.load(Relaxed) * 0x1000 }

/// Called by the display driver with the active pipe and panel size.
pub fn attach(mmio: u32, device: u32, pipe: u32, w: u32, h: u32) {
    if ![0x0152, 0x0156, 0x015a, 0x0162, 0x0166, 0x016a].contains(&device) { return }
    MMIO.store(mmio, Relaxed);
    PIPE.store(pipe, Relaxed);
    SCREEN.store(w << 16 | h, Relaxed);
}

pub fn request() { REQUEST.store(true, Relaxed) }
pub fn playing() -> bool { PLAYING.load(Relaxed) }
pub fn status() -> &'static [u8] {
    if MMIO.load(Relaxed) == 0 { return b"Video overlay needs Ivy Bridge" }
    match RESULT.load(Relaxed) {
        1 => b"Overlay accepted by the display",
        2 => b"Overlay was not accepted",
        _ => b"Video test runs for 10 seconds",
    }
}

/// Colour bars that scroll, with a bouncing white square. Two pixels share U and V.
unsafe fn paint(n: usize, frame: u32) {
    const BARS: [(u8, u8, u8); 8] = [(180, 128, 128), (162, 44, 142), (131, 156, 44), (112, 72, 58), (84, 184, 198), (65, 100, 212), (35, 212, 114), (16, 128, 128)];
    let bounce = |v: u32, max: u32| { let p = v % (2 * max); (if p < max { p } else { 2 * max - p }) as usize };
    let (bx, by) = (bounce(frame * 5, (W - 40) as u32), bounce(frame * 3, (H - 40) as u32));
    unsafe {
        let buf = (addr_of_mut!(PICTURES) as *mut u8).add(n * STEP);
        for y in 0..H {
            for x in (0..W).step_by(2) {
                let square = x >= bx && x < bx + 40 && y >= by && y < by + 40;
                let (l, u, v) = if square { (235, 128, 128) } else { BARS[(x + frame as usize * 2) / 40 % 8] };
                let p = buf.add((y * W + x) * 2) as *mut u32;
                write_volatile(p, u32::from_le_bytes([l, u, l, v]));
            }
        }
        // The display engine reads memory directly, not the CPU cache.
        for at in (0..LEN).step_by(64) { core::arch::x86::_mm_clflush(buf.add(at)) }
        core::arch::x86::_mm_mfence();
    }
}

unsafe fn begin(now: u32) {
    unsafe {
        let base = addr_of_mut!(PICTURES) as u32;
        for k in 0..(STEP * 2 / 4096) as u32 { wr(0x20_0000 + ((AT >> 12) + k) * 4, (base + k * 4096) | 0b011) }
        let _ = rd(0x20_0000 + (AT >> 12) * 4);
        wr(0x10_1008, 1);
        paint(0, 0);
        // Scaling on Ivy Bridge needs the low power watermarks off.
        let marks = &mut *addr_of_mut!(MARKS);
        for (k, m) in marks.iter_mut().enumerate() { *m = rd(0x45108 + k as u32 * 4); wr(0x45108 + k as u32 * 4, 0) }
        crate::ps2::delay_ms(40);
        let screen = SCREEN.load(Relaxed);
        let (sw, sh) = (screen >> 16, screen & 0xffff);
        let (w, h) = (960.min(sw), 540.min(sh - 48));
        wr(reg(0x70288), (W * 2) as u32); // stride
        wr(reg(0x7028c), ((sh - 48 - h) / 2) << 16 | (sw - w) / 2); // position
        wr(reg(0x70290), ((H - 1) << 16 | (W - 1)) as u32); // source size
        wr(reg(0x70304), 1 << 31 | (w - 1) << 16 | (h - 1)); // scale to w x h
        wr(reg(0x70284), 0);
        wr(reg(0x702a4), 0);
        wr(reg(0x70280), 1 << 31 | 1 << 14 | 1 << 13); // YUYV, enabled
        wr(reg(0x7029c), AT);
        crate::ps2::delay_ms(40);
        RESULT.store(if rd(reg(0x702ac)) & !0xfff == AT { 1 } else { 2 }, Relaxed);
        STARTED = now;
        LAST = now;
        FRAME = 0;
        PLAYING.store(true, Relaxed);
    }
}

unsafe fn end() {
    unsafe {
        wr(reg(0x70280), 0);
        wr(reg(0x70304), 0);
        wr(reg(0x7029c), 0);
        crate::ps2::delay_ms(40);
        let marks = &*core::ptr::addr_of!(MARKS);
        for (k, &m) in marks.iter().enumerate() { wr(0x45108 + k as u32 * 4, m) }
        PLAYING.store(false, Relaxed);
    }
}

/// Called from the main loop. True when the desktop should be redrawn.
pub fn tick(now: u32) -> bool {
    if MMIO.load(Relaxed) == 0 { return false }
    unsafe {
        if REQUEST.swap(false, Relaxed) && !playing() { begin(now); return true }
        if !playing() { return false }
        if now.wrapping_sub(STARTED) > 10_000 { end(); return true }
        if now.wrapping_sub(LAST) >= 33 {
            LAST = now;
            FRAME += 1;
            let n = (FRAME & 1) as usize;
            paint(n, FRAME);
            wr(reg(0x7029c), AT + (n * STEP) as u32);
        }
        false
    }
}
