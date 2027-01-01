//! Text grid used by the shell. Stores whole lines and wraps them to the window when drawing.
use crate::gfx::*;

const COLS: usize = 256;
/// Lines kept; the window shows the last ones that fit.
pub const ROWS: usize = 64;

#[derive(Clone, Copy)]
struct Row { ch: [u8; COLS], col: [u8; COLS], len: usize }
const EMPTY: Row = Row { ch: [0; COLS], col: [0; COLS], len: 0 };

pub struct Term { grid: [Row; ROWS], cur: usize, cursor: Option<(usize, usize)>, pub width: usize, pub visible: usize }

impl Term {
    pub fn new(width: usize) -> Term { Term { grid: [EMPTY; ROWS], cur: 0, cursor: None, width, visible: 20 } }

    pub fn clear(&mut self) {
        for r in self.grid.iter_mut() { r.len = 0 }
        self.cur = 0;
        self.cursor = None;
    }

    fn scroll(&mut self) {
        self.grid.copy_within(1.., 0);
        self.grid[ROWS - 1].len = 0;
    }

    pub fn newline(&mut self) {
        if self.cur + 1 < ROWS { self.cur += 1 } else { self.scroll() }
    }

    pub fn put(&mut self, c: u8, color: u8) {
        if c == b'\n' { return self.newline() }
        if self.grid[self.cur].len == COLS { self.newline() }
        let r = &mut self.grid[self.cur];
        r.ch[r.len] = c;
        r.col[r.len] = color;
        r.len += 1;
    }

    pub fn print(&mut self, s: &[u8], color: u8) {
        for &c in s {
            if c != b'\t' { self.put(c, color); continue }
            while text_width(&self.grid[self.cur].ch[..self.grid[self.cur].len]) < 190 { self.put(b' ', color) }
        }
    }

    pub fn mark(&self) -> (usize, usize) { (self.cur, self.grid[self.cur].len) }

    pub fn rewind(&mut self, m: (usize, usize)) {
        for i in m.0 + 1..=self.cur { self.grid[i].len = 0 }
        self.grid[m.0].len = m.1;
        self.cur = m.0;
    }

    /// Scrolls ahead of time so redrawing `len` characters does not move the mark.
    pub fn reserve(&mut self, m: &mut (usize, usize), len: usize) {
        let need = (m.1 + len) / COLS;
        while m.0 + need >= ROWS && m.0 > 0 {
            self.scroll();
            self.cur -= 1;
            m.0 -= 1;
        }
    }

    pub fn set_cursor(&mut self, on: bool) {
        self.cursor = if on { Some((self.cur, self.grid[self.cur].len)) } else { None };
    }

    /// Calls `f(wrapped line, x, index)` for every character and the end position of a row.
    fn walk(&self, row: usize, mut f: impl FnMut(usize, usize, usize)) -> usize {
        let r = &self.grid[row];
        let (mut line, mut px) = (0, 0);
        for k in 0..r.len {
            let w = glyph(r.ch[k])[0] as usize;
            if px > 0 && px + w + 2 > self.width { line += 1; px = 0 }
            f(line, px, k);
            px += w;
        }
        f(line, px, r.len);
        line + 1
    }

    pub fn render(&self, c: &mut Canvas, x: usize, y: usize) {
        let (mut first, mut total) = (self.cur, 0);
        loop {
            total += self.walk(first, |_, _, _| {});
            if total >= self.visible || first == 0 { break }
            first -= 1;
        }
        let skip = total.saturating_sub(self.visible);
        let mut above = 0;
        for row in first..=self.cur {
            let r = &self.grid[row];
            above += self.walk(row, |line, px, k| {
                let n = above + line;
                if n < skip || n - skip >= self.visible { return }
                let ly = y + (n - skip) * LH;
                if k < r.len { c.text(x + px, ly, x + self.width, &r.ch[k..k + 1], PALETTE[r.col[k] as usize]); }
                if self.cursor == Some((row, k)) { c.rect(x + px, ly + 2, 2, LH - 4, crate::theme::ACCENT) }
            });
        }
    }
}
