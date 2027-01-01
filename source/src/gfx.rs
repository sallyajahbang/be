use core::ptr::{addr_of_mut, write_volatile};

static FONT: &[u8] = include_bytes!("font.bin");
const GW: usize = 20;
const LH: usize = 22;
const MARGIN: usize = 8;
const COLS: usize = 220;
const ROWS: usize = 48;
const MAXW: usize = 1920;
const BG: u32 = 0x16161e;

pub const TEXT: u8 = 0;
pub const DIM: u8 = 1;
pub const GREEN: u8 = 2;
pub const RED: u8 = 3;
pub const YELLOW: u8 = 4;
pub const BLUE: u8 = 5;
pub const PURPLE: u8 = 6;
pub const CYAN: u8 = 7;
pub const ORANGE: u8 = 8;
const PALETTE: [u32; 9] = [0xd8dee9, 0x5c6370, 0x98c379, 0xe06c75, 0xe5c07b, 0x61afef, 0xc678dd, 0x56b6c2, 0xd19a66];

#[derive(Clone, Copy)]
struct Row { ch: [u8; COLS], col: [u8; COLS], len: usize, px: usize, dirty: bool }
const EMPTY: Row = Row { ch: [0; COLS], col: [0; COLS], len: 0, px: 0, dirty: true };

static mut LINE: [u32; MAXW * LH] = [0; MAXW * LH];
static mut GRID: [Row; ROWS] = [EMPTY; ROWS];

pub struct Term {
    fb: *mut u8, pitch: usize, width: usize, bytes: usize,
    rows: usize, cur: usize,
    cursor: Option<(usize, usize)>,
    grid: &'static mut [Row; ROWS],
}

fn glyph(c: u8) -> &'static [u8] {
    let i = if (32..=127).contains(&c) { c - 32 } else { b'?' - 32 } as usize;
    &FONT[i * (1 + GW * LH)..(i + 1) * (1 + GW * LH)]
}

fn blend(fg: u32, a: u32) -> u32 {
    let mix = |s: u32| ((((fg >> s) & 255) * a + ((BG >> s) & 255) * (255 - a)) / 255) << s;
    mix(16) | mix(8) | mix(0)
}

impl Term {
    pub unsafe fn new(fb: *mut u8, pitch: usize, width: usize, height: usize, bpp: usize) -> Term {
        let mut t = Term {
            fb, pitch, width: width.min(MAXW), bytes: bpp / 8,
            rows: ((height - 2 * MARGIN) / LH).min(ROWS), cur: 0, cursor: None,
            grid: unsafe { &mut *addr_of_mut!(GRID) },
        };
        for y in 0..height {
            for x in 0..width { t.pixel(x, y, BG) }
        }
        t.clear();
        t
    }

    fn pixel(&mut self, x: usize, y: usize, c: u32) {
        unsafe {
            let p = self.fb.add(y * self.pitch + x * self.bytes);
            if self.bytes == 4 {
                write_volatile(p as *mut u32, c);
            } else {
                for i in 0..3 { write_volatile(p.add(i), (c >> (8 * i)) as u8) }
            }
        }
    }

    pub fn clear(&mut self) {
        for r in self.grid.iter_mut() { *r = EMPTY }
        self.cur = 0;
        self.cursor = None;
    }

    pub fn newline(&mut self) {
        if self.cur + 1 < self.rows {
            self.cur += 1;
            return;
        }
        self.grid.copy_within(1..self.rows, 0);
        self.grid[self.cur] = EMPTY;
        for r in self.grid.iter_mut() { r.dirty = true }
    }

    pub fn put(&mut self, c: u8, color: u8) {
        if c == b'\n' { return self.newline() }
        let w = glyph(c)[0] as usize;
        let r = &self.grid[self.cur];
        if r.len == COLS || r.px + w + 2 * MARGIN + 2 > self.width { self.newline() }
        let r = &mut self.grid[self.cur];
        r.ch[r.len] = c;
        r.col[r.len] = color;
        r.len += 1;
        r.px += w;
        r.dirty = true;
    }

    pub fn print(&mut self, s: &[u8], color: u8) {
        for &c in s {
            if c != b'\t' { self.put(c, color); continue }
            while self.grid[self.cur].px < 190 { self.put(b' ', color) }
        }
    }

    /// Posisi (baris, kolom) saat ini, untuk menggambar ulang baris input.
    pub fn mark(&self) -> (usize, usize) { (self.cur, self.grid[self.cur].len) }

    pub fn rewind(&mut self, m: (usize, usize)) {
        for i in m.0..=self.cur {
            let keep = if i == m.0 { m.1 } else { 0 };
            let r = &mut self.grid[i];
            r.px = r.ch[..keep].iter().map(|&c| glyph(c)[0] as usize).sum();
            r.len = keep;
            r.dirty = true;
        }
        self.cur = m.0;
    }

    /// Berapa baris layar sudah tergulung jika teks sepanjang ini dicetak dari `m`.
    pub fn reserve(&mut self, m: &mut (usize, usize), len: usize) {
        let need = (len * GW) / (self.width - 2 * MARGIN) + 1;
        while m.0 + need >= self.rows && m.0 > 0 {
            let old = self.cur;
            self.cur = self.rows - 1;
            self.newline();
            self.cur = old - 1;
            m.0 -= 1;
        }
    }

    pub fn set_cursor(&mut self, on: bool) {
        if let Some((row, _)) = self.cursor.take() { self.grid[row].dirty = true }
        if on {
            let r = &mut self.grid[self.cur];
            r.dirty = true;
            self.cursor = Some((self.cur, r.px));
        }
    }

    pub fn flush(&mut self) {
        let line = unsafe { &mut *addr_of_mut!(LINE) };
        let w = self.width;
        for i in 0..self.rows {
            if !self.grid[i].dirty { continue }
            self.grid[i].dirty = false;
            line[..w * LH].fill(BG);
            let r = &self.grid[i];
            let mut x = MARGIN;
            for k in 0..r.len {
                let g = glyph(r.ch[k]);
                let fg = PALETTE[r.col[k] as usize];
                for y in 0..LH {
                    for gx in 0..GW {
                        let a = g[1 + y * GW + gx] as u32;
                        if a != 0 && x + gx < w { line[y * w + x + gx] = blend(fg, a) }
                    }
                }
                x += g[0] as usize;
            }
            if let Some((row, px)) = self.cursor {
                if row == i {
                    for y in 2..LH - 2 {
                        for dx in 0..2 { line[y * w + MARGIN + px + dx] = 0x7aa2f7 }
                    }
                }
            }
            for y in 0..LH {
                for x in 0..w { self.pixel(x, MARGIN + i * LH + y, line[y * w + x]) }
            }
        }
    }
}
