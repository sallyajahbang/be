use crate::fs::{Fs, NAME, NODES, ROOT};
use crate::gfx::*;
use crate::shell::Shell;
use crate::term::{Term, ROWS};
use crate::Key;

const TERM: usize = 0;
const FILES: usize = 1;
const TASKS: usize = 2;
const NAMES: [&[u8]; 3] = [b"Terminal", b"Files", b"Task Manager"];
const SIZE: [(usize, usize); 3] = [(760, ROWS * LH + 44), (660, 420), (440, 296)];
const TOOLS: [&[u8]; 8] = [b"Up", b"New Folder", b"New File", b"Copy", b"Cut", b"Paste", b"Rename", b"Delete"];
const TITLE: usize = 28;
const BAR: usize = 38;

#[derive(Clone, Copy, PartialEq)]
enum Fx { Open, Close, Switch }

fn lerp(a: usize, b: usize, t: u32) -> usize { (a as isize + (b as isize - a as isize) * t as isize / 256) as usize }

struct Num { b: [u8; 12], at: usize }
fn num(mut v: u32) -> Num {
    let mut n = Num { b: [0; 12], at: 12 };
    loop {
        n.at -= 1;
        n.b[n.at] = b'0' + (v % 10) as u8;
        v /= 10;
        if v == 0 { return n }
    }
}
impl Num { fn s(&self) -> &[u8] { &self.b[self.at..] } }

#[derive(Default)]
pub struct Stats { pub ram_mb: u32, pub kernel_kb: u32, pub load: u32, pub uptime: u32, pub time: (u8, u8, u8) }

struct Files {
    dir: usize,
    sel: Option<usize>,
    top: usize,
    view: Option<usize>,
    clip: Option<(usize, bool)>,
    rename: Option<([u8; NAME], usize)>,
    msg: &'static str,
    last_click: (usize, u32),
}

pub struct Desktop {
    pub term: Term,
    pub shell: Shell,
    files: Files,
    open: [bool; 3],
    order: [usize; 3], // last = front
    pos: [(usize, usize); 3],
    pub mouse: (usize, usize),
    down: bool,
    drag: Option<(usize, usize, usize)>,
    task_sel: usize,
    pub stats: Stats,
    pub now: u32,
    pub display: &'static str,
    anim: Option<(usize, Fx, u32)>,
    reset_term: bool,
    w: usize,
    h: usize,
}

/// Directory entries, folders first.
fn list(fs: &Fs, dir: usize, out: &mut [usize; NODES]) -> usize {
    let mut n = 0;
    for want in [true, false] {
        for i in fs.children(dir) {
            if fs.n[i].dir == want { out[n] = i; n += 1 }
        }
    }
    n
}

fn hit(p: (usize, usize), x: usize, y: usize, w: usize, h: usize) -> bool {
    p.0 >= x && p.0 < x + w && p.1 >= y && p.1 < y + h
}

impl Desktop {
    pub fn new(mut shell: Shell, w: usize, h: usize) -> Desktop {
        let mut term = Term::new(SIZE[TERM].0.min(w) - 16);
        term.print(b"SallyOS 0.5", PURPLE);
        term.print(b"  type help\n", DIM);
        shell.prompt(&mut term);
        let files = Files { dir: shell.cwd, sel: None, top: 0, view: None, clip: None, rename: None, msg: "", last_click: (0, 0) };
        Desktop { term, shell, files, open: [true, false, false], order: [FILES, TASKS, TERM],
            pos: [(40, 40), (240, 120), (500, 200)], mouse: (w / 2, h / 2), down: false, drag: None,
            task_sel: TERM, stats: Stats::default(), now: 0, display: "", anim: None, reset_term: false, w, h }
    }

    fn front(&self) -> Option<usize> { self.order.iter().rev().copied().find(|&a| self.open[a]) }

    pub fn intro(&mut self) { self.anim = Some((TERM, Fx::Open, self.now)) }

    /// True while frames are still needed, including the final one.
    pub fn animating(&mut self) -> bool {
        let Some((_, fx, start)) = self.anim else { return false };
        if self.now.wrapping_sub(start) >= duration(fx) { self.anim = None }
        true
    }

    fn raise(&mut self, app: usize) {
        if !self.open[app] {
            self.anim = Some((app, Fx::Open, self.now));
        } else if self.front() != Some(app) {
            self.anim = Some((app, Fx::Switch, self.now));
        }
        if app == TERM && core::mem::take(&mut self.reset_term) {
            self.term.clear();
            self.shell.prompt(&mut self.term);
        }
        self.open[app] = true;
        let at = self.order.iter().position(|&a| a == app).unwrap_or(0);
        self.order[at..].rotate_left(1);
    }

    fn hide(&mut self, app: usize) {
        if !self.open[app] { return }
        self.open[app] = false;
        self.anim = Some((app, Fx::Close, self.now));
    }

    fn close(&mut self, app: usize) {
        if app == TERM && self.open[app] { self.reset_term = true }
        self.hide(app);
    }

    pub fn key(&mut self, k: Key) {
        match k {
            Key::F(n) => return self.raise(n as usize),
            Key::Switch => {
                // Bring the bottom-most open window to the front.
                if let Some(a) = self.order.iter().copied().find(|&a| self.open[a]) { self.raise(a) }
                return
            }
            Key::CloseWindow => { if let Some(a) = self.front() { self.close(a) } return }
            _ => {}
        }
        match self.front() {
            Some(TERM) => self.shell.key(k, &mut self.term),
            Some(FILES) => self.files_key(k),
            Some(TASKS) => match k {
                Key::Up => self.task_sel = self.task_sel.saturating_sub(1),
                Key::Down => self.task_sel = (self.task_sel + 1).min(2),
                Key::Del => self.close(self.task_sel),
                _ => {}
            },
            _ => {}
        }
    }

    fn files_key(&mut self, k: Key) {
        if let Some((mut name, mut n)) = self.files.rename {
            match k {
                Key::Char(c) if n < NAME => { name[n] = c; n += 1 }
                Key::Back => n = n.saturating_sub(1),
                Key::Cancel => { self.files.rename = None; return }
                Key::Enter => {
                    self.files.rename = None;
                    if let Some(i) = self.files.sel {
                        let fs = &mut *self.shell.fs;
                        let new = &name[..n];
                        let r = if n == 0 || new.contains(&b'/') || new == b"." || new == b".." {
                            Err("invalid name")
                        } else if fs.resolve(self.files.dir, new).is_some() {
                            Err("name already exists")
                        } else {
                            fs.transfer(self.files.dir, i, new, false)
                        };
                        self.files.msg = r.err().unwrap_or("renamed");
                    }
                    return;
                }
                _ => {}
            }
            self.files.rename = Some((name, n));
            return;
        }
        let mut e = [0; NODES];
        let n = list(self.shell.fs, self.files.dir, &mut e);
        let at = self.files.sel.and_then(|s| e[..n].iter().position(|&i| i == s));
        match k {
            Key::Up | Key::Down if n > 0 => {
                let next = match at {
                    Some(a) if matches!(k, Key::Up) => a.saturating_sub(1),
                    Some(a) => (a + 1).min(n - 1),
                    None => 0,
                };
                self.files.sel = Some(e[next]);
                self.files.top = self.files.top.clamp(next.saturating_sub(12), next);
            }
            Key::Enter => self.open_selected(),
            Key::Back => self.tool(0),
            Key::Del => self.tool(7),
            _ => {}
        }
    }

    fn open_selected(&mut self) {
        let f = &mut self.files;
        let Some(i) = f.sel else { return };
        if self.shell.fs.n[i].dir {
            f.dir = i;
            f.sel = None;
            f.top = 0;
        } else {
            f.view = Some(i);
        }
    }

    fn tool(&mut self, t: usize) {
        let cwd = self.shell.cwd;
        let fs = &mut *self.shell.fs;
        let f = &mut self.files;
        f.msg = "";
        if f.view.take().is_some() && t == 0 { return }
        match (t, f.sel) {
            (0, _) => { f.dir = fs.n[f.dir].parent; f.sel = None; f.top = 0 }
            (1 | 2, _) => {
                let base: &[u8] = if t == 1 { b"folder" } else { b"file" };
                let mut name = [0; 16];
                name[..base.len()].copy_from_slice(base);
                for k in 1..100 {
                    let d = num(k);
                    let end = base.len() + d.s().len();
                    name[base.len()..end].copy_from_slice(d.s());
                    match fs.create(f.dir, &name[..end], t == 1) {
                        Ok(i) => { f.sel = Some(i); return }
                        Err(e) => f.msg = e,
                    }
                    if f.msg != "already exists" { return }
                }
            }
            (3 | 4, Some(i)) => { f.clip = Some((i, t == 3)); f.msg = if t == 3 { "copied" } else { "cut" } }
            (5, _) => match f.clip {
                Some((i, copy)) if fs.n[i].used => {
                    let r = fs.transfer(f.dir, i, b".", copy);
                    if !copy && r.is_ok() { f.clip = None }
                    f.msg = r.err().unwrap_or("pasted");
                }
                _ => f.msg = "clipboard is empty",
            },
            (6, Some(i)) => {
                let old = fs.name(i);
                let mut b = [0; NAME];
                b[..old.len()].copy_from_slice(old);
                f.rename = Some((b, old.len()));
            }
            (7, Some(i)) => {
                if fs.inside(cwd, i) { f.msg = "in use by Terminal"; return }
                fs.remove(i);
                f.sel = None;
                f.clip = None;
            }
            _ => f.msg = "select an item first",
        }
    }

    pub fn pointer(&mut self, dx: i32, dy: i32, left: bool, now: u32) -> bool {
        let step = |v: usize, d: i32, max: usize| (v as i32 + d).clamp(0, max as i32 - 1) as usize;
        self.mouse = (step(self.mouse.0, dx, self.w), step(self.mouse.1, dy, self.h));
        let pressed = left && !self.down;
        self.down = left;
        let released = !left && self.drag.is_some();
        if !left { self.drag = None }
        if let Some((app, ox, oy)) = self.drag {
            self.pos[app] = (self.mouse.0.saturating_sub(ox), self.mouse.1.saturating_sub(oy).min(self.h - BAR - TITLE));
        }
        if pressed { self.click(now) }
        // Only these need the desktop redrawn; plain movement just moves the pointer.
        pressed || released || self.drag.is_some()
    }

    fn click(&mut self, now: u32) {
        let m = self.mouse;
        if m.1 >= self.h - BAR {
            let a = m.0.saturating_sub(8) / 140;
            if a < 3 {
                if self.front() == Some(a) { self.hide(a) } else { self.raise(a) }
            }
            return;
        }
        let Some(app) = self.order.iter().rev().copied()
            .find(|&a| self.open[a] && hit(m, self.pos[a].0, self.pos[a].1, SIZE[a].0, SIZE[a].1)) else { return };
        self.raise(app);
        let (x, y) = self.pos[app];
        let w = SIZE[app].0;
        if m.1 < y + TITLE {
            if m.0 >= x + w - 30 { self.close(app) } else { self.drag = Some((app, m.0 - x, m.1 - y)) }
            return;
        }
        if app == TASKS {
            let row = (m.1 - y - TITLE) / LH;
            if (1..4).contains(&row) { self.task_sel = row - 1 }
            if hit(m, x + 12, y + SIZE[TASKS].1 - 34, 90, 26) { self.close(self.task_sel) }
        } else if app == FILES {
            if self.files.rename.is_some() { return }
            if m.1 < y + TITLE + 32 {
                let mut bx = x + 8;
                for (t, label) in TOOLS.iter().enumerate() {
                    let bw = button_width(label);
                    if m.0 >= bx && m.0 < bx + bw { return self.tool(t) }
                    bx += bw + 4;
                }
            } else if self.files.view.is_none() && m.1 >= y + TITLE + 64 {
                let mut e = [0; NODES];
                let n = list(self.shell.fs, self.files.dir, &mut e);
                let row = self.files.top + (m.1 - y - TITLE - 64) / LH;
                if row < n {
                    let double = self.files.last_click.0 == e[row] && now <= self.files.last_click.1 + 1;
                    self.files.sel = Some(e[row]);
                    self.files.last_click = (e[row], now);
                    if double { self.open_selected() }
                } else {
                    self.files.sel = None;
                }
            }
        }
    }

    /// Drops references to nodes that were removed from the terminal.
    fn validate(&mut self) {
        let fs = &*self.shell.fs;
        let f = &mut self.files;
        if !fs.n[f.dir].used || !fs.n[f.dir].dir { f.dir = ROOT }
        if f.sel.is_some_and(|i| !fs.n[i].used || fs.n[i].parent != f.dir) { f.sel = None; f.rename = None }
        if f.view.is_some_and(|i| !fs.n[i].used || fs.n[i].dir) { f.view = None }
    }

    pub fn render(&mut self, c: &mut Canvas) {
        self.validate();
        for y in 0..c.h {
            let t = (y * 40 / c.h) as u32;
            c.rect(0, y, c.w, 1, 0x1a1b2e + t * 0x010001);
        }
        let front = self.front();
        let moving = self.anim.map(|a| a.0);
        for app in self.order {
            if self.open[app] && moving != Some(app) { self.draw_window(c, app, front == Some(app)) }
        }
        if let Some((app, fx, start)) = self.anim {
            let t = (self.now.wrapping_sub(start) * 256 / duration(fx)).min(256);
            let t = 256 - (256 - t) * (256 - t) / 256; // ease out
            let ((x, y), (w, h)) = (self.pos[app], SIZE[app]);
            let from: Rect = match fx {
                Fx::Switch => (x + w / 40, y + h / 40, w - w / 20, h - h / 20),
                _ => (8 + app * 140, c.h - BAR + 5, 132, BAR - 10),
            };
            // `amount` runs from 0 (at `from`) to 256 (the full window).
            let amount = if fx == Fx::Close { 256 - t } else { t };
            let to = (lerp(from.0, x, amount), lerp(from.1, y, amount), lerp(from.2, w, amount), lerp(from.3, h, amount));
            let alpha = if fx == Fx::Switch { 160 + amount * 96 / 256 } else { amount };
            c.begin_layer((x, y, w, h));
            self.draw_window(c, app, front == Some(app));
            c.end_layer((x, y, w, h), to, alpha);
        }
        // Taskbar
        let top = c.h - BAR;
        c.rect(0, top, c.w, BAR, 0x11111a);
        for a in 0..3 {
            let x = 8 + a * 140;
            c.rect(x, top + 5, 132, BAR - 10, if front == Some(a) { 0x3b4261 } else { 0x1f2130 });
            if self.open[a] { c.rect(x + 8, top + BAR - 7, 116, 2, 0x7aa2f7) }
            c.text(x + 12, top + 8, x + 128, NAMES[a], 0xd8dee9);
        }
        let (h, m, _) = self.stats.time;
        let clock = [b'0' + h / 10, b'0' + h % 10, b':', b'0' + m / 10, b'0' + m % 10];
        c.text(c.w - 60, top + 8, c.w, &clock, 0xd8dee9);
    }

    fn draw_window(&self, c: &mut Canvas, app: usize, active: bool) {
        let ((x, y), (w, h)) = (self.pos[app], SIZE[app]);
        c.rect(x, y, w, h, 0x3b4261);
        c.rect(x + 1, y + 1, w - 2, h - 2, 0x16161e);
        c.rect(x + 1, y + 1, w - 2, TITLE - 1, if active { 0x2f3552 } else { 0x202233 });
        c.text(x + 10, y + 4, x + w - 32, NAMES[app], 0xe0e4f0);
        c.rect(x + w - 24, y + 7, 14, 14, 0xe06c75);
        match app {
            TERM => self.term.render(c, x + 8, y + TITLE + 8),
            FILES => self.draw_files(c, x, y + TITLE, w, h - TITLE),
            _ => self.draw_tasks(c, x, y + TITLE, w, h - TITLE),
        }
    }

    fn draw_files(&self, c: &mut Canvas, x: usize, y: usize, w: usize, h: usize) {
        let fs = &*self.shell.fs;
        let f = &self.files;
        let end = x + w - 8;
        let mut bx = x + 8;
        for label in TOOLS {
            let bw = button_width(label);
            c.rect(bx, y + 4, bw, 24, 0x2a2e42);
            c.text(bx + 8, y + 5, end, label, 0xd8dee9);
            bx += bw + 4;
        }
        let mut p = [0; 256];
        let n = fs.path(f.view.unwrap_or(f.dir), &mut p);
        c.text(x + 10, y + 36, end, &p[..n], PALETTE[BLUE as usize]);
        let bottom = y + h - LH - 4;
        if let Some(i) = f.view {
            let mut ly = y + 64;
            for line in fs.n[i].data[..fs.n[i].len].split(|&b| b == b'\n') {
                if ly + LH > bottom { break }
                c.text(x + 12, ly, end, line, 0xd8dee9);
                ly += LH;
            }
        } else {
            let mut e = [0; NODES];
            let count = list(fs, f.dir, &mut e);
            for (row, &i) in e[..count].iter().skip(f.top).enumerate() {
                let ly = y + 64 + row * LH;
                if ly + LH > bottom { break }
                if f.sel == Some(i) { c.rect(x + 4, ly, w - 8, LH, 0x34406b) }
                let node = &fs.n[i];
                let color = PALETTE[if node.dir { BLUE } else { TEXT } as usize];
                let nx = c.text(x + 12, ly, end, fs.name(i), color);
                if node.dir {
                    c.text(nx, ly, end, b"/", color);
                } else {
                    let sx = c.text(x + w - 110, ly, end, num(node.len as u32).s(), 0x6b7385);
                    c.text(sx, ly, end, b" B", 0x6b7385);
                }
            }
        }
        if let Some((name, n)) = &f.rename {
            let nx = c.text(x + 10, bottom, end, b"Rename to: ", PALETTE[YELLOW as usize]);
            let nx = c.text(nx, bottom, end, &name[..*n], 0xffffff);
            c.rect(nx, bottom + 3, 2, 16, 0x7aa2f7);
        } else {
            c.text(x + 10, bottom, end, f.msg.as_bytes(), PALETTE[YELLOW as usize]);
        }
    }

    fn draw_tasks(&self, c: &mut Canvas, x: usize, y: usize, w: usize, h: usize) {
        let end = x + w - 8;
        c.text(x + 12, y, end, b"Application", 0x6b7385);
        c.text(x + 260, y, end, b"Status", 0x6b7385);
        for a in 0..3 {
            let ly = y + (a + 1) * LH;
            if self.task_sel == a { c.rect(x + 4, ly, w - 8, LH, 0x34406b) }
            c.text(x + 12, ly, end, NAMES[a], 0xd8dee9);
            let (s, col): (&[u8], u8) = if self.open[a] { (b"Running", GREEN) } else { (b"Closed", DIM) };
            c.text(x + 260, ly, end, s, PALETTE[col as usize]);
        }
        let s = &self.stats;
        let used = self.shell.fs.n.iter().filter(|n| n.used).count() as u32;
        let rows: [(&[u8], u32, &[u8]); 5] = [
            (b"UI load", s.load, b" %"), (b"RAM", s.ram_mb, b" MB"), (b"Kernel memory", s.kernel_kb, b" KB"),
            (b"FS nodes", used, b" / 128"), (b"Uptime", s.uptime, b" s"),
        ];
        for (k, (label, v, unit)) in rows.iter().enumerate() {
            let ly = y + 4 * LH + 6 + k * 19;
            c.text(x + 12, ly, end, label, 0x9aa3b8);
            let nx = c.text(x + 180, ly, end, num(*v).s(), 0xd8dee9);
            c.text(nx, ly, end, unit, 0xd8dee9);
        }
        c.text(x + 12, y + h - 58, end, self.display.as_bytes(), 0x9aa3b8);
        let px = c.text(x + 260, y + h - 31, end, num(c.w as u32).s(), 0x6b7385);
        let px = c.text(px, y + h - 31, end, b" x ", 0x6b7385);
        c.text(px, y + h - 31, end, num(c.h as u32).s(), 0x6b7385);
        c.rect(x + 12, y + h - 34, 90, 26, 0x8a3b47);
        c.text(x + 25, y + h - 32, end, b"End Task", 0xffffff);
    }
}

fn button_width(label: &[u8]) -> usize {
    label.iter().map(|&b| glyph(b)[0] as usize).sum::<usize>() + 16
}

fn duration(fx: Fx) -> u32 {
    match fx { Fx::Open => 220, Fx::Close => 170, Fx::Switch => 140 }
}
