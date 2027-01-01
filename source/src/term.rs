//! Text grid used by the shell.
use crate::gfx::*;

const COLS: usize = 160;
/// Lines kept; the window shows the last ones that fit.
pub const ROWS: usize = 64;

#[derive(Clone, Copy)]
struct Row { ch: [u8; COLS], col: [u8; COLS], len: usize, px: usize }
const EMPTY: Row = Row { ch: [0; COLS], col: [0; COLS], len: 0, px: 0 };

pub struct Term { grid: [Row; ROWS], cur: usize, cursor: Option<(usize, usize)>, pub width: usize, pub visible: usize }

impl Term {
    pub fn new(width: usize) -> Term { Term { grid: [EMPTY; ROWS], cur: 0, cursor: None, width, visible: 20 } }

    pub fn clear(&mut self) {
        self.grid = [EMPTY; ROWS];
        self.cur = 0;
        self.cursor = None;
    }

    fn scroll(&mut self) {
        self.grid.copy_within(1.., 0);
        self.grid[ROWS - 1] = EMPTY;
    }

    pub fn newline(&mut self) {
        if self.cur + 1 < ROWS { self.cur += 1 } else { self.scroll() }
    }

    pub fn put(&mut self, c: u8, color: u8) {
        if c == b'\n' { return self.newline() }
        let w = glyph(c)[0] as usize;
        let r = &self.grid[self.cur];
        if r.len == COLS || r.px + w + 2 > self.width { self.newline() }
        let r = &mut self.grid[self.cur];
        r.ch[r.len] = c;
        r.col[r.len] = color;
        r.len += 1;
        r.px += w;
    }

    pub fn print(&mut self, s: &[u8], color: u8) {
        for &c in s {
            if c != b'\t' { self.put(c, color); continue }
            while self.grid[self.cur].px < 190 { self.put(b' ', color) }
        }
    }

    pub fn mark(&self) -> (usize, usize) { (self.cur, self.grid[self.cur].len) }

    pub fn rewind(&mut self, m: (usize, usize)) {
        for i in m.0..=self.cur {
            let keep = if i == m.0 { m.1 } else { 0 };
            let r = &mut self.grid[i];
            r.px = r.ch[..keep].iter().map(|&c| glyph(c)[0] as usize).sum();
            r.len = keep;
        }
        self.cur = m.0;
    }

    /// Scrolls ahead of time so redrawing `len` characters does not move the mark.
    pub fn reserve(&mut self, m: &mut (usize, usize), len: usize) {
        let need = (len * 10) / self.width + 1;
        while m.0 + need >= ROWS && m.0 > 0 {
            self.scroll();
            self.cur -= 1;
            m.0 -= 1;
        }
    }

    pub fn set_cursor(&mut self, on: bool) {
        self.cursor = if on { Some((self.cur, self.grid[self.cur].px)) } else { None };
    }

    pub fn render(&self, c: &mut Canvas, x: usize, y: usize) {
        let first = (self.cur + 1).saturating_sub(self.visible);
        for (i, r) in self.grid.iter().skip(first).take(self.visible).enumerate() {
            let mut px = x;
            for k in 0..r.len {
                px = c.text(px, y + i * LH, x + self.width, &r.ch[k..k + 1], PALETTE[r.col[k] as usize]);
            }
        }
        if let Some((row, px)) = self.cursor {
            if row >= first && row - first < self.visible { c.rect(x + px, y + (row - first) * LH + 2, 2, LH - 4, crate::theme::ACCENT) }
        }
    }
}
