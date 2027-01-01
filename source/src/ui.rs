//! Small helpers shared by the apps: geometry, numbers and MD3 controls.
use crate::gfx::*;
use crate::theme::*;

pub fn hit(p: (usize, usize), r: Rect) -> bool {
    p.0 >= r.0 && p.0 < r.0 + r.2 && p.1 >= r.1 && p.1 < r.1 + r.3
}

/// A fixed-size text builder for labels such as "12 MB / 512 MB".
#[derive(Clone, Copy)]
pub struct Text { b: [u8; 64], n: usize }

impl Text {
    pub fn new() -> Text { Text { b: [0; 64], n: 0 } }
    pub fn s(mut self, s: &[u8]) -> Text {
        for &c in s {
            if self.n < self.b.len() { self.b[self.n] = c; self.n += 1 }
        }
        self
    }
    pub fn n(self, mut v: u32) -> Text {
        let mut d = [0; 10];
        let mut at = 10;
        loop {
            at -= 1;
            d[at] = b'0' + (v % 10) as u8;
            v /= 10;
            if v == 0 { break }
        }
        self.s(&d[at..])
    }
    /// Two digits, for clocks and hexadecimal-free padding.
    pub fn two(self, v: u8) -> Text { self.s(&[b'0' + v / 10, b'0' + v % 10]) }
    pub fn hex4(self, v: u32) -> Text {
        let h = b"0123456789abcdef";
        self.s(&[h[(v >> 12 & 15) as usize], h[(v >> 8 & 15) as usize], h[(v >> 4 & 15) as usize], h[(v & 15) as usize]])
    }
    pub fn get(&self) -> &[u8] { &self.b[..self.n] }
}

pub fn card(c: &mut Canvas, r: Rect, color: u32) { c.round(r, 14, color) }

/// A pill button with an icon and a label.
pub fn button(c: &mut Canvas, r: Rect, icon: usize, label: &[u8], filled: bool) {
    let (bg, fg) = if filled { (PRIMARY, ON_PRIMARY) } else { (HIGHEST, ON_SURFACE) };
    c.round(r, r.3 / 2, bg);
    let width = 20 + 6 + text_width(label);
    let x = r.0 + r.2.saturating_sub(width) / 2;
    c.icon(x, r.1 + (r.3 - 20) / 2, 20, icon, fg);
    c.text(x + 26, r.1 + (r.3 - LH) / 2, r.0 + r.2, label, fg);
}

/// A round button that holds only an icon.
pub fn icon_button(c: &mut Canvas, r: Rect, icon: usize, bg: u32, fg: u32) {
    c.round(r, r.3.min(r.2) / 2, bg);
    c.icon(r.0 + (r.2 - 20) / 2, r.1 + (r.3 - 20) / 2, 20, icon, fg);
}
