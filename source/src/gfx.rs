//! Back buffer drawing. Only rows that changed are copied to video memory.
use core::ptr::{addr_of_mut, write_volatile};

static FONT: &[u8] = include_bytes!("font.bin");
static ICONS: &[u8] = include_bytes!("icons.bin");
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
pub const PALETTE: [u32; 9] = [0xece0e0, 0x8d8182, 0xa6d38c, 0xff6b6b, 0xf0c674, 0xffb3b1, 0xe8707c, 0x8fd0cf, 0xf0a36b];

static mut BACK: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
static mut FRONT: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
// Off-screen copies used by window animations.
// Kept small: the kernel loads at a fixed address, so a large image may not fit below firmware memory.
pub const SW: usize = 800;
pub const SH: usize = 600;
static mut SPRITE: [u32; SW * SH] = [0; SW * SH];
static mut UNDER: [u32; SW * SH] = [0; SW * SH];

pub type Rect = (usize, usize, usize, usize);

pub fn glyph(c: u8) -> &'static [u8] {
    let i = if (32..=127).contains(&c) { c - 32 } else { b'?' - 32 } as usize;
    &FONT[i * (1 + GW * LH)..(i + 1) * (1 + GW * LH)]
}

/// Coverage (0..=256) of a pixel in a corner of radius `k`; (0, 0) is the outermost.
fn coverage(dx: usize, dy: usize, k: usize) -> u32 {
    let (mut hit, r) = (0, (k * 8) as i32);
    for i in 0..4 {
        for j in 0..4 {
            let (px, py) = (r - (dx * 8 + i * 2 + 1) as i32, r - (dy * 8 + j * 2 + 1) as i32);
            if px * px + py * py <= r * r { hit += 16 }
        }
    }
    hit
}

pub fn text_width(s: &[u8]) -> usize { s.iter().map(|&b| glyph(b)[0] as usize).sum() }

pub struct Canvas {
    fb: *mut u8, pitch: usize, bytes: usize,
    pub w: usize, pub h: usize,
    back: &'static mut [u32; MAXW * MAXH],
    front: &'static mut [u32; MAXW * MAXH],
    pointer: (usize, usize),
    /// Drawing is limited to x0, y0, x1, y1.
    bounds: (usize, usize, usize, usize),
}

impl Canvas {
    pub unsafe fn new(fb: *mut u8, pitch: usize, width: usize, height: usize, bpp: usize) -> Canvas {
        unsafe {
            // A new mode may expose old video memory, so start from black.
            core::ptr::write_bytes(fb, 0, pitch * height);
            let (w, h) = (width.min(MAXW), height.min(MAXH));
            Canvas { fb, pitch, bytes: bpp / 8, w, h,
                back: &mut *addr_of_mut!(BACK), front: &mut *addr_of_mut!(FRONT), pointer: (0, 0), bounds: (0, 0, w, h) }
        }
    }

    /// Limits drawing to `r` until `unclip`.
    pub fn set_clip(&mut self, r: Rect) {
        self.bounds = (r.0.min(self.w), r.1.min(self.h), (r.0 + r.2).min(self.w), (r.1 + r.3).min(self.h));
    }

    pub fn unclip(&mut self) { self.bounds = (0, 0, self.w, self.h) }

    fn blend(&mut self, x: usize, y: usize, fg: u32, a: u32) {
        let (x0, y0, x1, y1) = self.bounds;
        if a == 0 || x < x0 || x >= x1 || y < y0 || y >= y1 { return }
        let p = &mut self.back[y * self.w + x];
        let bg = *p;
        let mix = |m: u32| (((fg & m) * a + (bg & m) * (256 - a)) >> 8) & m;
        *p = mix(0xff00ff) | mix(0x00ff00);
    }

    pub fn rect(&mut self, x: usize, y: usize, w: usize, h: usize, c: u32) {
        let (x0, y0, bx, by) = self.bounds;
        let (a, b) = (x.max(x0), (x + w).min(bx));
        if a >= b { return }
        for row in y.max(y0)..(y + h).min(by) {
            self.back[row * self.w + a..row * self.w + b].fill(c);
        }
    }

    /// Translucent rectangle, `a` from 0 to 256.
    pub fn tint(&mut self, r: Rect, c: u32, a: u32) {
        for y in r.1..(r.1 + r.3).min(self.h) {
            for x in r.0..(r.0 + r.2).min(self.w) { self.blend(x, y, c, a) }
        }
    }

    /// Filled rectangle with anti-aliased rounded corners.
    pub fn round(&mut self, r: Rect, radius: usize, c: u32) {
        let (x, y, w, h) = r;
        let k = radius.min(w / 2).min(h / 2);
        self.rect(x + k, y, w - 2 * k, h, c);
        self.rect(x, y + k, k, h - 2 * k, c);
        self.rect(x + w - k, y + k, k, h - 2 * k, c);
        for dy in 0..k {
            for dx in 0..k {
                let a = coverage(dx, dy, k);
                self.blend(x + dx, y + dy, c, a);
                self.blend(x + w - 1 - dx, y + dy, c, a);
                self.blend(x + dx, y + h - 1 - dy, c, a);
                self.blend(x + w - 1 - dx, y + h - 1 - dy, c, a);
            }
        }
    }

    /// Soft drop shadow around (not under) a rounded window.
    pub fn shadow(&mut self, r: Rect, radius: usize) {
        let (x, y, w, h) = r;
        for d in 1..=8usize {
            let a = (9 - d) as u32 * 7;
            let (l, t) = (x.saturating_sub(d), (y + 4).saturating_sub(d));
            let (rt, bt) = (x + w + d - 1, y + h + d + 3);
            for px in l + radius..(rt + 1).saturating_sub(radius) {
                self.blend(px, bt, 0, a);
                if t < y { self.blend(px, t, 0, a) }
            }
            for py in t + radius..(bt + 1).saturating_sub(radius) {
                if x >= d { self.blend(l, py, 0, a) }
                self.blend(rt, py, 0, a);
            }
        }
    }

    /// Draws icon `id` at 20, 28 or 48 pixels.
    pub fn icon(&mut self, x: usize, y: usize, size: usize, id: usize, fg: u32) {
        let before = match size { 20 => 0, 28 => 20 * 20, _ => 20 * 20 + 28 * 28 };
        let size = match size { 20 => 20, 28 => 28, _ => 48 };
        let mask = &ICONS[before * crate::icons::COUNT + id * size * size..][..size * size];
        for row in 0..size {
            for col in 0..size {
                let a = mask[row * size + col] as u32;
                self.blend(x + col, y + row, fg, a + (a >> 7));
            }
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
    pub fn end_layer(&mut self, r: Rect, to: Rect, alpha: u32, radius: usize) {
        self.copy(r, addr_of_mut!(SPRITE), true);
        self.copy(r, addr_of_mut!(UNDER), false);
        let (_, _, sw, sh) = self.clip(r);
        let (x, y, w, h) = to;
        if w == 0 || h == 0 || sw == 0 || sh == 0 { return }
        let sprite = unsafe { &*addr_of_mut!(SPRITE) };
        let mix = |s: u32, d: u32, m: u32| (((s & m) * alpha + (d & m) * (256 - alpha)) >> 8) & m;
        for dy in 0..h.min(self.h.saturating_sub(y)) {
            let sy = dy * sh / h;
            let src = sy * SW;
            for dx in 0..w.min(self.w.saturating_sub(x)) {
                let sx = dx * sw / w;
                // Keep the background visible outside the rounded corners.
                let (cx, cy) = (sx.min(sw - 1 - sx), sy.min(sh - 1 - sy));
                if cx < radius && cy < radius && coverage(cx, cy, radius) < 128 { continue }
                let s = sprite[src + sx];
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
            for gy in 0..LH {
                for gx in 0..GW {
                    let a = g[1 + gy * GW + gx] as u32;
                    self.blend(x + gx, y + gy, fg, a + (a >> 7));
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
