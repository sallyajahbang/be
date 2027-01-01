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
pub const PALETTE: [u32; 9] = [0xeef6ff, 0x7f95b2, 0x9fe6c4, 0xff8f96, 0xf7da87, 0x8fdcff, 0xf7da87, 0x6fe6e0, 0xffc794];

static mut BACK: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
static mut FRONT: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
// Off-screen copies for the boot animation.
const SW: usize = 72;
const SH: usize = 22;
static mut SPRITE: [u32; SW * SH] = [0; SW * SH];
static mut UNDER: [u32; SW * SH] = [0; SW * SH];
// Wallpaper at half resolution, and two quarter resolution buffers for the blur.
static mut WALL: [u32; MAXW * MAXH] = [0; MAXW * MAXH];
const BW: usize = MAXW / 4 + 8;
const BH: usize = MAXH / 4 + 8;
static mut BLUR: [u32; BW * BH] = [0; BW * BH];
static mut TEMP: [u32; BW * BH] = [0; BW * BH];
static mut ROW: [u32; MAXW + 2] = [0; MAXW + 2];

/// Per channel `a * (n - t) / n + b * t / n` for n = 16.
fn lerp16(a: u32, b: u32, t: u32) -> u32 {
    let m = |k: u32| (((a & k) * (16 - t) + (b & k) * t) >> 4) & k;
    m(0xff00ff) | m(0x00ff00)
}

fn mix256(fg: u32, bg: u32, a: u32) -> u32 {
    let m = |k: u32| (((fg & k) * a + (bg & k) * (256 - a)) >> 8) & k;
    m(0xff00ff) | m(0x00ff00)
}

/// One box blur pass of radius 2 along `len` pixels spaced `step` apart.
fn box_blur(src: &[u32], dst: &mut [u32], start: usize, step: usize, len: usize) {
    let at = |i: isize| src[start + i.clamp(0, len as isize - 1) as usize * step];
    let (mut rb, mut g) = (0, 0);
    for k in -2..=2 {
        rb += at(k) & 0xff00ff;
        g += at(k) & 0x00ff00;
    }
    for i in 0..len as isize {
        // x * 13108 >> 16 divides by 5; red and blue share a word.
        let r = (rb >> 16) * 13108 >> 16;
        let b = (rb & 0xffff) * 13108 >> 16;
        dst[start + i as usize * step] = (r << 16) | ((((g >> 8) * 13108) >> 16) << 8) | b;
        let (add, drop) = (at(i + 3), at(i - 2));
        rb = rb + (add & 0xff00ff) - (drop & 0xff00ff);
        g = g + (add & 0x00ff00) - (drop & 0x00ff00);
    }
}

/// Soft colour blobs and two waves on deep navy.
fn paint_wallpaper(out: &mut [u32], w: usize, h: usize) {
    // (x, y, radius) in screen fractions, colour, strength.
    const BLOBS: [(f32, f32, f32, [f32; 3], f32); 6] = [
        (0.12, 0.18, 0.55, [47.0, 117.0, 196.0], 0.95),
        (0.85, 0.12, 0.50, [91.0, 205.0, 240.0], 0.70),
        (0.72, 0.80, 0.55, [36.0, 72.0, 170.0], 0.95),
        (0.20, 0.92, 0.38, [247.0, 218.0, 135.0], 0.60),
        (0.52, 0.42, 0.34, [111.0, 230.0, 224.0], 0.38),
        (0.98, 0.52, 0.28, [238.0, 246.0, 255.0], 0.30),
    ];
    let (ww, wh) = (w / 2 + 1, h / 2 + 1);
    for y in 0..wh {
        for x in 0..ww {
            let (u, v) = (x as f32 / ww as f32, y as f32 / wh as f32);
            let mut c = [10.0 + 6.0 * v, 20.0 + 10.0 * v, 40.0 + 20.0 * v];
            let mix = |c: &mut [f32; 3], to: [f32; 3], t: f32| {
                for k in 0..3 { c[k] += (to[k] - c[k]) * t }
            };
            for &(bx, by, r, color, strength) in &BLOBS {
                let (dx, dy) = (u - bx, (v - by) * 0.62);
                let f = 1.0 - (dx * dx + dy * dy) / (r * r);
                if f > 0.0 { mix(&mut c, color, f * f * strength) }
            }
            // A parabolic sine is close enough for a wave.
            let wave = |p: f32| {
                let t = p - (p as i32) as f32;
                if t < 0.5 { 16.0 * t * (0.5 - t) } else { -16.0 * (t - 0.5) * (1.0 - t) }
            };
            for &(base, amp, freq, phase, color) in &[
                (0.62, 0.09, 0.9, 0.15, [143.0, 220.0, 255.0]),
                (0.76, 0.07, 1.3, 0.60, [47.0, 117.0, 196.0]),
            ] {
                let d = v - (base + amp * wave(u * freq + phase));
                // A one pixel ramp smooths the crest.
                let edge = (d * wh as f32 + 0.5).clamp(0.0, 1.0);
                if edge > 0.0 && d < 0.22 {
                    let f = 1.0 - d.max(0.0) / 0.22;
                    mix(&mut c, color, f * f * 0.24 * edge);
                }
            }
            let dither = ((x * 7 + y * 13) % 4) as f32 * 0.25;
            let p = |k: usize| (c[k] + dither).clamp(0.0, 255.0) as u32;
            out[y * ww + x] = (p(0) << 16) | (p(1) << 8) | p(2);
        }
    }
}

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
    painted: bool,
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
                back: &mut *addr_of_mut!(BACK), front: &mut *addr_of_mut!(FRONT), pointer: (0, 0), painted: false, bounds: (0, 0, w, h) }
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

    pub fn wallpaper(&mut self) {
        let wall = unsafe { &mut *addr_of_mut!(WALL) };
        let len = self.w * self.h;
        if !self.painted {
            // Paint at half size (in the back buffer, which is redrawn anyway), then smooth up.
            let ww = self.w / 2 + 1;
            paint_wallpaper(&mut self.back[..], self.w, self.h);
            let avg = |a: u32, b: u32| ((a & 0xfefefe) >> 1) + ((b & 0xfefefe) >> 1);
            for y in 0..self.h {
                let (top, low) = (y / 2 * ww, (y / 2 + (y & 1)) * ww);
                for x in 0..self.w {
                    let (a, b) = (x / 2, x / 2 + (x & 1));
                    wall[y * self.w + x] = avg(avg(self.back[top + a], self.back[top + b]), avg(self.back[low + a], self.back[low + b]));
                }
            }
            self.painted = true;
        }
        self.back[..len].copy_from_slice(&wall[..len]);
    }

    /// Frosted glass: blurs what is behind the rounded rectangle, then covers it with `tint` at `a` / 256.
    pub fn glass(&mut self, r: Rect, radius: usize, tint: u32, a: u32) {
        let (x, y, w, h) = r;
        let (bx0, by0, bx1, by1) = self.bounds;
        let (x0, y0, x1, y1) = (x.max(bx0), y.max(by0), (x + w).min(bx1), (y + h).min(by1));
        if x0 >= x1 || y0 >= y1 { return }
        let blur = unsafe { &mut *addr_of_mut!(BLUR) };
        let temp = unsafe { &mut *addr_of_mut!(TEMP) };
        // Shrink the area (plus a margin) to a quarter.
        let (sx, sy) = (x0.saturating_sub(8), y0.saturating_sub(8));
        let sw = (((x1 + 8).min(self.w) - sx) / 4 + 2).min(BW);
        let sh = (((y1 + 8).min(self.h) - sy) / 4 + 2).min(BH);
        for j in 0..sh {
            let a_row = (sy + j * 4).min(self.h - 1) * self.w;
            let b_row = (sy + j * 4 + 2).min(self.h - 1) * self.w;
            for i in 0..sw {
                let (l, m) = ((sx + i * 4).min(self.w - 1), (sx + i * 4 + 2).min(self.w - 1));
                let top = lerp16(self.back[a_row + l], self.back[a_row + m], 8);
                let bottom = lerp16(self.back[b_row + l], self.back[b_row + m], 8);
                blur[j * BW + i] = lerp16(top, bottom, 8);
            }
        }
        for _ in 0..2 {
            for j in 0..sh { box_blur(blur, temp, j * BW, 1, sw) }
            for i in 0..sw { box_blur(temp, blur, i, BW, sh) }
        }
        let k = radius.min(w / 2).min(h / 2);
        let mut line = [0u32; BW];
        let row = unsafe { &mut *addr_of_mut!(ROW) };
        for py in y0..y1 {
            // The blur is smooth enough that rows and pixels can be filled in pairs.
            if py == y0 || (py - y0) & 1 == 0 {
                // Bilinear: blend two blurred rows first, then along the row.
                let v = (py - sy).saturating_sub(2);
                let (j, fy) = ((v / 4).min(sh - 2), (v % 4) as u32 * 4);
                for i in 0..sw { line[i] = mix256(tint, lerp16(blur[j * BW + i], blur[(j + 1) * BW + i], fy), a) }
                let mut px = x0;
                while px < x1 {
                    let u = (px - sx).saturating_sub(2);
                    let i = (u / 4).min(sw - 2);
                    let c = lerp16(line[i], line[i + 1], (u % 4) as u32 * 4);
                    row[px] = c;
                    row[px + 1] = c;
                    px += 2;
                }
            }
            let dy = (py - y).min(y + h - 1 - py);
            let at = py * self.w;
            let (left, right) = if dy < k { ((x + k).clamp(x0, x1), (x + w - k).clamp(x0, x1)) } else { (x0, x1) };
            if left < right { self.back[at + left..at + right].copy_from_slice(&row[left..right]) }
            if dy < k {
                for px in (x0..left).chain(right.max(left)..x1) {
                    let dx = (px - x).min(x + w - 1 - px);
                    self.back[at + px] = mix256(row[px], self.back[at + px], coverage(dx.min(k - 1), dy, k));
                }
            }
        }
    }

    /// Translucent rounded rectangle.
    pub fn veil(&mut self, r: Rect, radius: usize, c: u32, a: u32) {
        let (x, y, w, h) = r;
        let (bx0, by0, bx1, by1) = self.bounds;
        let k = radius.min(w / 2).min(h / 2);
        let (x0, x1) = (x.max(bx0), (x + w).min(bx1));
        if x0 >= x1 { return }
        // The colour's share is the same for every pixel.
        let (rb, g) = ((c & 0xff00ff) * a, (c & 0x00ff00) * a);
        for py in y.max(by0)..(y + h).min(by1) {
            let dy = (py - y).min(y + h - 1 - py);
            let at = py * self.w;
            let (left, right) = if dy < k { ((x + k).clamp(x0, x1), (x + w - k).clamp(x0, x1)) } else { (x0, x1) };
            if left < right {
                for p in &mut self.back[at + left..at + right] {
                    let bg = *p;
                    *p = (((rb + (bg & 0xff00ff) * (256 - a)) >> 8) & 0xff00ff) | (((g + (bg & 0x00ff00) * (256 - a)) >> 8) & 0x00ff00);
                }
            }
            if dy < k {
                for px in (x0..left).chain(right.max(left)..x1) {
                    let dx = (px - x).min(x + w - 1 - px);
                    let a = a * coverage(dx.min(k - 1), dy, k) >> 8;
                    self.back[at + px] = mix256(c, self.back[at + px], a);
                }
            }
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
        const SPREAD: i32 = 14;
        let (x, y, w, h) = (r.0 as i32, r.1 as i32, r.2 as i32, r.3 as i32);
        let k = (radius as i32).min(w / 2).min(h / 2);
        // How far outside the rounded rectangle a point is.
        let outside = |px: i32, py: i32, top: i32| {
            let dx = (x + k - px).max(px - (x + w - 1 - k)).max(0);
            let dy = (top + k - py).max(py - (top + h - 1 - k)).max(0);
            ((dx * dx + dy * dy) as u32).isqrt() as i32 - k
        };
        for py in (y - SPREAD).max(0)..(y + h + SPREAD + 4).min(self.h as i32) {
            // Rows through the middle only need the two sides.
            let middle = py >= y + k + 4 && py < y + h - k;
            let spans = if middle { [(x - SPREAD, x), (x + w, x + w + SPREAD)] } else { [(x - SPREAD, x + w + SPREAD), (0, 0)] };
            for (from, to) in spans {
                for px in from.max(0)..to.min(self.w as i32) {
                    if outside(px, py, y) <= 0 { continue }
                    // The shadow itself sits 4 pixels lower.
                    let d = outside(px, py, y + 4).max(0);
                    if d < SPREAD {
                        let a = ((SPREAD - d) * (SPREAD - d) * 64 / (SPREAD * SPREAD)) as u32;
                        self.blend(px as usize, py as usize, 0, a);
                    }
                }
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
    /// `kind` 0 is the arrow; 1 to 4 are resize arrows: horizontal, vertical, `\\` and `/`.
    pub fn cursor(&mut self, at: (usize, usize), kind: u8) {
        let old = core::mem::replace(&mut self.pointer, at);
        for y in old.1.saturating_sub(10)..(old.1 + 18).min(self.h) {
            for x in old.0.saturating_sub(10)..(old.0 + 14).min(self.w) {
                let i = y * self.w + x;
                self.show(i, x, y, self.back[i]);
            }
        }
        if kind == 0 {
            for row in 0..16 {
                let len = if row < 12 { row + 1 } else { 16 - row };
                for col in 0..len {
                    let edge = col == 0 || col == len - 1 || row == 15;
                    self.dot(at.0 as isize + col as isize, at.1 as isize + row as isize, if edge { 0 } else { 0xffffff });
                }
            }
        } else {
            // A double headed arrow along (ux, uy): black pass first, then white inside.
            let (ux, uy): (isize, isize) = match kind { 1 => (1, 0), 2 => (0, 1), 3 => (1, 1), _ => (1, -1) };
            let reach: isize = if kind >= 3 { 6 } else { 8 };
            for (grow, color) in [(1isize, 0u32), (0, 0xffffff)] {
                for t in -reach..=reach {
                    let head = (reach - t.abs()).min(4);
                    let half = if head < 4 { head } else { 0 };
                    for s in -half - grow..=half + grow {
                        let (x, y) = (at.0 as isize + ux * t - uy * s, at.1 as isize + uy * t + ux * s);
                        self.dot(x, y, color);
                        if kind >= 3 { self.dot(x + 1, y, color) }
                    }
                }
            }
        }
        // Push write-combined pixels out to the display now.
        unsafe { core::arch::x86::_mm_sfence() }
    }

    fn dot(&mut self, x: isize, y: isize, c: u32) {
        if x < 0 || y < 0 || x as usize >= self.w || y as usize >= self.h { return }
        let (x, y) = (x as usize, y as usize);
        self.show(y * self.w + x, x, y, c);
    }
}
