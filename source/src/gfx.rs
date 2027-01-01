//! Back buffer drawing. Only rows that changed are copied to video memory.
use core::ptr::{addr_of_mut, write_volatile};

static FONT: &[u8] = include_bytes!("font.bin");
const GW: usize = 20;
pub const LH: usize = 22;
pub const MAXW: usize = 1600;
pub const MAXH: usize = 900;

pub const TEXT: u8 = 0;
pub const DIM: u8 = 1;
pub const GREEN: u8 = 2;
pub const RED: u8 = 3;
pub const YELLOW: u8 = 4;
pub const BLUE: u8 = 5;
pub const PURPLE: u8 = 6;
pub const CYAN: u8 = 7;
pub const ORANGE: u8 = 8;
pub const PALETTE: [u32; 9] = [0xd8dee9, 0x6b7385, 0x98c379, 0xe06c75, 0xe5c07b, 0x61afef, 0xc678dd, 0x56b6c2, 0xd19a66];

static mut BACK: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
static mut FRONT: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
// Off-screen copies used by window animations.
const SW: usize = 800;
const SH: usize = 520;
static mut SPRITE: [u32; SW * SH] = [0; SW * SH];
static mut UNDER: [u32; SW * SH] = [0; SW * SH];

pub type Rect = (usize, usize, usize, usize);

pub fn glyph(c: u8) -> &'static [u8] {
    let i = if (32..=127).contains(&c) { c - 32 } else { b'?' - 32 } as usize;
    &FONT[i * (1 + GW * LH)..(i + 1) * (1 + GW * LH)]
}

pub struct Canvas {
    fb: *mut u8, pitch: usize, bytes: usize,
    pub w: usize, pub h: usize,
    back: &'static mut [u32; MAXW * MAXH],
    front: &'static mut [u32; MAXW * MAXH],
    pointer: (usize, usize),
}

impl Canvas {
    pub unsafe fn new(fb: *mut u8, pitch: usize, width: usize, height: usize, bpp: usize) -> Canvas {
        unsafe {
            // A new mode may expose old video memory, so start from black.
            core::ptr::write_bytes(fb, 0, pitch * height);
            Canvas { fb, pitch, bytes: bpp / 8, w: width.min(MAXW), h: height.min(MAXH),
                back: &mut *addr_of_mut!(BACK), front: &mut *addr_of_mut!(FRONT), pointer: (0, 0) }
        }
    }

    pub fn rect(&mut self, x: usize, y: usize, w: usize, h: usize, c: u32) {
        let x1 = (x + w).min(self.w);
        if x >= x1 { return }
        for row in y..(y + h).min(self.h) {
            self.back[row * self.w + x..row * self.w + x1].fill(c);
        }
    }

    fn clip(&self, r: Rect) -> Rect {
        let (x, y) = (r.0.min(self.w), r.1.min(self.h));
        (x, y, r.2.min(SW).min(self.w - x), r.3.min(SH).min(self.h - y))
    }

    fn copy(&mut self, r: Rect, buf: *mut [u32; SW * SH], save: bool) {
        let (x, y, w, h) = self.clip(r);
        let buf = unsafe { &mut *buf };
        for row in 0..h {
            let screen = &mut self.back[(y + row) * self.w + x..][..w];
            let kept = &mut buf[row * SW..][..w];
            if save { kept.copy_from_slice(screen) } else { screen.copy_from_slice(kept) }
        }
    }

    /// Call before drawing something that will be animated at `r`.
    pub fn begin_layer(&mut self, r: Rect) { self.copy(r, addr_of_mut!(UNDER), true) }

    /// Lifts the drawn layer off the screen, then puts it back scaled into `to` with `alpha` 0..=256.
    pub fn end_layer(&mut self, r: Rect, to: Rect, alpha: u32) {
        self.copy(r, addr_of_mut!(SPRITE), true);
        self.copy(r, addr_of_mut!(UNDER), false);
        let (_, _, sw, sh) = self.clip(r);
        let (x, y, w, h) = to;
        if w == 0 || h == 0 || sw == 0 || sh == 0 { return }
        let sprite = unsafe { &*addr_of_mut!(SPRITE) };
        let mix = |s: u32, d: u32, m: u32| (((s & m) * alpha + (d & m) * (256 - alpha)) >> 8) & m;
        for dy in 0..h.min(self.h.saturating_sub(y)) {
            let src = (dy * sh / h) * SW;
            for dx in 0..w.min(self.w.saturating_sub(x)) {
                let s = sprite[src + dx * sw / w];
                let d = &mut self.back[(y + dy) * self.w + x + dx];
                *d = mix(s, *d, 0xff00ff) | mix(s, *d, 0x00ff00);
            }
        }
    }

    /// Draws text up to x = `end`; returns the new x.
    pub fn text(&mut self, mut x: usize, y: usize, end: usize, s: &[u8], fg: u32) -> usize {
        for &ch in s {
            let g = glyph(ch);
            let adv = g[0] as usize;
            if x + adv > end.min(self.w) { break }
            for gy in 0..LH.min(self.h.saturating_sub(y)) {
                for gx in 0..GW.min(self.w - x) {
                    let a = g[1 + gy * GW + gx] as u32;
                    if a == 0 { continue }
                    let p = &mut self.back[(y + gy) * self.w + x + gx];
                    let bg = *p;
                    let mix = |s: u32| ((((fg >> s) & 255) * a + ((bg >> s) & 255) * (255 - a)) / 255) << s;
                    *p = mix(16) | mix(8) | mix(0);
                }
            }
            x += adv;
        }
        x
    }

    fn show(&mut self, i: usize, x: usize, y: usize, c: u32) {
        if c == self.front[i] { return }
        self.front[i] = c;
        unsafe {
            let p = self.fb.add(y * self.pitch + x * self.bytes);
            if self.bytes == 4 {
                write_volatile(p as *mut u32, c);
            } else {
                for k in 0..3 { write_volatile(p.add(k), (c >> (8 * k)) as u8) }
            }
        }
    }

    pub fn present(&mut self) {
        for y in 0..self.h {
            let r = y * self.w..(y + 1) * self.w;
            if self.back[r.clone()] == self.front[r.clone()] { continue }
            for (x, i) in r.enumerate() { self.show(i, x, y, self.back[i]) }
        }
    }

    /// Draws the pointer straight to the screen, so moving it never redraws the desktop.
    pub fn cursor(&mut self, at: (usize, usize)) {
        let old = core::mem::replace(&mut self.pointer, at);
        for y in old.1..(old.1 + 16).min(self.h) {
            for x in old.0..(old.0 + 12).min(self.w) {
                let i = y * self.w + x;
                self.show(i, x, y, self.back[i]);
            }
        }
        for row in 0..16 {
            let len = if row < 12 { row + 1 } else { 16 - row };
            for col in 0..len {
                let (x, y) = (at.0 + col, at.1 + row);
                if x >= self.w || y >= self.h { continue }
                let edge = col == 0 || col == len - 1 || row == 15;
                self.show(y * self.w + x, x, y, if edge { 0 } else { 0xffffff });
            }
        }
        // Push write-combined pixels out to the display now.
        unsafe { core::arch::x86::_mm_sfence() }
    }
}
