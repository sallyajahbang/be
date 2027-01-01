//! Ivy Bridge GPU: clock requests, and 2D copies on the blitter ring.
//! The blitter is off until `gpu on`, and turns itself off if a copy times out.
use core::ptr::{addr_of, addr_of_mut, read_volatile, write_volatile};
use core::sync::atomic::{AtomicBool, AtomicU32, Ordering::Relaxed};

static MMIO: AtomicU32 = AtomicU32::new(0);
static ON: AtomicBool = AtomicBool::new(false);
static SCREEN: AtomicU32 = AtomicU32::new(0);
static REQUEST: AtomicBool = AtomicBool::new(false);
static FAILED: AtomicBool = AtomicBool::new(false);

/// GPU address of the ring; one status page and the source image follow it.
const AT: u32 = 112 << 20;
const STATUS: u32 = AT + 4096;
pub const SOURCE: u32 = AT + 8192;

#[repr(C, align(4096))]
struct Page([u32; 1024]);
static mut RING: Page = Page([0; 1024]);
static mut DONE: Page = Page([0; 1024]);
static mut TAIL: u32 = 0;
static mut SEQ: u32 = 0;
static mut SRC: (u32, u32) = (0, 0);

unsafe fn rd(r: u32) -> u32 { unsafe { read_volatile((MMIO.load(Relaxed) + r) as *const u32) } }
unsafe fn wr(r: u32, v: u32) { unsafe { write_volatile((MMIO.load(Relaxed) + r) as *mut u32, v) } }

/// Called by the display driver. Only Ivy Bridge is handled.
pub fn attach(mmio: u32, device: u32) {
    if [0x0152, 0x0156, 0x015a, 0x0162, 0x0166, 0x016a].contains(&device) { MMIO.store(mmio, Relaxed) }
}
pub fn set_screen(at: u32) { SCREEN.store(at, Relaxed) }
pub fn screen() -> u32 { SCREEN.load(Relaxed) }
pub fn request() { FAILED.store(false, Relaxed); REQUEST.store(true, Relaxed) }
pub fn take_request() -> bool { REQUEST.swap(false, Relaxed) }
pub fn present() -> bool { MMIO.load(Relaxed) != 0 }
pub fn active() -> bool { ON.load(Relaxed) }
pub fn failed() -> bool { FAILED.load(Relaxed) }

fn wake() -> bool {
    unsafe {
        wr(0xa188, 0x0001_0001);
        let start = crate::ps2::millis();
        while rd(0x13_0040) & 1 == 0 {
            if crate::ps2::millis().wrapping_sub(start) > 20 { return false }
        }
        true
    }
}

pub fn frequency(mode: u8) {
    if !present() || !wake() { return }
    unsafe {
        let cap = rd(0x14_5998);
        let (top, mid, low) = (cap & 0xff, (cap >> 8) & 0xff, (cap >> 16) & 0xff);
        let f = match mode { crate::power::MAX => top, crate::power::BALANCED => mid, _ => low };
        if f != 0 && f != 0xff { wr(0xa008, f << 25) }
        if !active() { wr(0xa188, 0x0001_0000) }
    }
}

/// Current GPU clock in MHz, 0 if unknown.
pub fn mhz() -> u32 {
    if !present() { return 0 }
    unsafe { ((rd(0xa01c) >> 8) & 0x7f) * 50 }
}

pub fn off() {
    ON.store(false, Relaxed);
    if present() { unsafe { wr(0x2203c, 0); wr(0xa188, 0x0001_0000) } }
}

/// `image` is the page aligned, identity mapped source of every later copy.
pub fn on(image: u32, len: u32) -> bool {
    if !present() || !wake() { return false }
    unsafe {
        SRC = (image, len);
        let map = |at: u32, phys: u32| wr(0x20_0000 + (at >> 12) * 4, phys | 0b101); // cached in LLC
        map(AT, addr_of!(RING) as u32);
        map(STATUS, addr_of!(DONE) as u32);
        for k in 0..len.div_ceil(4096) { map(SOURCE + k * 4096, image + k * 4096) }
        let _ = rd(0x20_0000 + (AT >> 12) * 4);
        wr(0x10_1008, 1);
        wr(0x2203c, 0);
        wr(0x22034, 0);
        wr(0x22030, 0);
        wr(0x22038, AT);
        wr(0x2203c, 1);
        TAIL = 0;
        // Test: copy 8x8 pixels inside the source image and check them.
        let p = image as *mut u32;
        for i in 0..8 { write_volatile(p.add(i), 0x5a11_0000 + i as u32); write_volatile(p.add(64 + i), 0) }
        ON.store(true, Relaxed);
        let ok = copy(SOURCE + 256, 32, SOURCE, 32, 0, 0, 8, 1) && (0..8).all(|i| read_volatile(p.add(64 + i)) == 0x5a11_0000 + i as u32);
        if !ok { off(); FAILED.store(true, Relaxed) }
        ok
    }
}

/// Copies the rectangle x0..x1, y0..y1 of 32 bpp pixels and waits for it.
pub fn copy(dst: u32, dst_pitch: u32, src: u32, src_pitch: u32, x0: u32, y0: u32, x1: u32, y1: u32) -> bool {
    unsafe {
        SEQ = SEQ.wrapping_add(1);
        let cmd = [
            0x54f0_0006, (3 << 24) | (0xcc << 16) | dst_pitch, (y0 << 16) | x0, (y1 << 16) | x1, dst,
            (y0 << 16) | x0, src_pitch, src,
            0x1300_4002, STATUS | 4, SEQ, 0, 0, 0, 0, 0,
        ];
        let ring = addr_of_mut!(RING) as *mut u32;
        for (i, &v) in cmd.iter().enumerate() { write_volatile(ring.add(TAIL as usize / 4 + i), v) }
        TAIL = (TAIL + 64) % 4096;
        core::arch::x86::_mm_mfence();
        wr(0x22030, TAIL);
        let start = crate::ps2::millis();
        while read_volatile(addr_of!(DONE) as *const u32) != SEQ {
            if crate::ps2::millis().wrapping_sub(start) > 50 {
                off();
                FAILED.store(true, Relaxed);
                return false;
            }
        }
        true
    }
}
