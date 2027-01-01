//! File Manager: sidebar of places, icon grid, right-click menu and drag-and-drop.
use crate::fs::{Fs, Ref, NAME, NODES, ROOT};
use crate::gfx::*;
use crate::icons;
use crate::theme::*;
use crate::ui::*;
use crate::Key;

/// Standard folders created inside /home at boot.
pub const FOLDERS: [&[u8]; 5] = [b"Downloads", b"Documents", b"Photos", b"Music", b"Videos"];

const PLACES: [(&[u8], usize, &[u8]); 7] = [
    (b"Internal OS", icons::DRIVE, b"/"),
    (b"Home", icons::HOME, b"/home"),
    (b"Downloads", icons::DOWNLOAD, b"/home/Downloads"),
    (b"Documents", icons::DOCUMENT, b"/home/Documents"),
    (b"Photos", icons::PHOTO, b"/home/Photos"),
    (b"Music", icons::MUSIC, b"/home/Music"),
    (b"Videos", icons::VIDEO, b"/home/Videos"),
];

const CELL: (usize, usize) = (104, 92);

#[derive(Clone, Copy, PartialEq)]
pub enum Act { Open, Cut, Copy, Paste, Rename, Delete, NewFolder, NewFile, Up }

#[derive(Clone, Copy)]
struct Press { item: Ref, start: (usize, usize), double: bool }

#[derive(Clone, Copy)]
struct Rename { target: Ref, name: [u8; NAME], n: usize }

pub struct Files {
    dir: Ref,
    sel: Option<Ref>,
    view: Option<Ref>,
    top: usize,
    clip: Option<(Ref, bool)>,
    rename: Option<Rename>,
    press: Option<Press>,
    pub drag: Option<Ref>,
    msg: &'static str,
    last_click: Option<(Ref, u32)>,
}

struct Layout { side: Rect, up: Rect, path: Rect, grid: Rect, cols: usize, rows: usize }

fn layout(r: Rect) -> Layout {
    let (x, y, w, h) = r;
    let side = (x, y, 168, h);
    let main = x + 176;
    let width = (x + w).saturating_sub(main + 8);
    let grid = (main, y + 48, width, h.saturating_sub(48 + 30));
    Layout {
        side,
        up: (main, y + 8, 32, 32),
        path: (main + 40, y + 8, width.saturating_sub(40), 32),
        grid,
        cols: ((width.saturating_sub(12)) / CELL.0).max(1),
        rows: (grid.3 / CELL.1).max(1),
    }
}

fn place_rect(l: &Layout, k: usize) -> Rect { (l.side.0 + 8, l.side.1 + 10 + k * 36, l.side.2 - 12, 34) }

fn cell(l: &Layout, k: usize) -> Rect {
    (l.grid.0 + (k % l.cols) * CELL.0 + 4, l.grid.1 + (k / l.cols) * CELL.1 + 2, CELL.0 - 6, CELL.1 - 4)
}

fn dialog(r: Rect) -> (Rect, Rect, Rect, Rect) {
    let w = 340.min(r.2 - 20);
    let (x, y) = (r.0 + (r.2 - w) / 2, r.1 + (r.3.saturating_sub(150)) / 2);
    ((x, y, w, 150), (x + 16, y + 46, w - 32, 38), (x + w - 226, y + 100, 104, 34), (x + w - 114, y + 100, 98, 34))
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

/// /home and the standard folders cannot be moved, renamed or deleted here.
fn system(fs: &Fs, i: usize) -> bool {
    let p = fs.n[i].parent;
    (p == ROOT && fs.name(i) == b"home") || (p != ROOT && fs.n[p].parent == ROOT && fs.name(p) == b"home" && fs.n[i].dir && FOLDERS.contains(&fs.name(i)))
}

/// `name`, or `name2`, `name3`... if it is taken in `dir`.
fn free_name(fs: &Fs, dir: usize, base: &[u8], out: &mut [u8; NAME]) -> usize {
    // Insert the number before the extension.
    let dot = base.iter().rposition(|&c| c == b'.').filter(|&d| d > 0).unwrap_or(base.len());
    let len = base.len().min(NAME);
    out[..len].copy_from_slice(&base[..len]);
    if fs.child(dir, base).is_none() { return len }
    for k in 2..200 {
        let t = Text::new().s(&base[..dot]).n(k).s(&base[dot..]);
        if t.get().len() > NAME { break }
        if fs.child(dir, t.get()).is_none() {
            out[..t.get().len()].copy_from_slice(t.get());
            return t.get().len();
        }
    }
    len
}

impl Files {
    pub fn new(fs: &Fs, dir: usize) -> Files {
        Files { dir: fs.handle(dir), sel: None, view: None, top: 0, clip: None, rename: None, press: None, drag: None, msg: "", last_click: None }
    }

    fn dir(&self, fs: &Fs) -> usize { fs.get(self.dir).unwrap_or(ROOT) }

    /// Drops references to items that were removed elsewhere.
    pub fn validate(&mut self, fs: &Fs) {
        if fs.get(self.dir).is_none() { self.dir = fs.handle(ROOT) }
        let dir = self.dir(fs);
        let here = |r: Ref| fs.get(r).is_some_and(|i| fs.n[i].parent == dir);
        if self.sel.is_some_and(|r| !here(r)) { self.sel = None }
        if self.view.is_some_and(|r| fs.get(r).is_none()) { self.view = None }
        if self.clip.is_some_and(|(r, _)| fs.get(r).is_none()) { self.clip = None }
        if self.rename.is_some_and(|n| fs.get(n.target).is_none()) { self.rename = None }
        if self.drag.is_some_and(|r| fs.get(r).is_none()) { self.drag = None }
    }

    fn enter(&mut self, fs: &Fs, dir: usize) {
        self.dir = fs.handle(dir);
        self.sel = None;
        self.view = None;
        self.top = 0;
        self.msg = "";
    }

    fn go(&mut self, fs: &mut Fs, k: usize) {
        let path = PLACES[k].2;
        // Recreate a standard folder that was removed from the Terminal.
        let found = fs.resolve(ROOT, path).or_else(|| {
            let (d, name) = fs.split(ROOT, path).ok()?;
            fs.create(d, name, true).ok()
        });
        match found {
            Some(d) if fs.n[d].dir => self.enter(fs, d),
            _ => self.msg = "folder not found",
        }
    }

    fn open(&mut self, fs: &Fs, i: usize) {
        if fs.n[i].dir { self.enter(fs, i) } else { self.view = Some(fs.handle(i)) }
    }

    fn move_into(&mut self, fs: &mut Fs, cwd: usize, item: usize, dir: usize) {
        if fs.n[item].parent == dir || item == dir { return }
        self.msg = if system(fs, item) {
            "system folder cannot be moved"
        } else if fs.inside(cwd, item) {
            "in use by Terminal"
        } else if fs.child(dir, fs.name(item)).is_some() {
            "name already exists there"
        } else {
            // "." relative to `dir` means "into `dir`".
            fs.transfer(dir, item, b".", false).err().unwrap_or("moved")
        };
        self.sel = None;
    }

    pub fn act(&mut self, fs: &mut Fs, cwd: usize, act: Act) {
        self.msg = "";
        let dir = self.dir(fs);
        let sel = self.sel.and_then(|r| fs.get(r));
        match (act, sel) {
            (Act::Up, _) => {
                if self.view.take().is_none() { let p = fs.n[dir].parent; self.enter(fs, p) }
            }
            (Act::NewFolder | Act::NewFile, _) => {
                self.view = None;
                let folder = act == Act::NewFolder;
                let mut name = [0; NAME];
                let n = free_name(fs, dir, if folder { b"folder" } else { b"file.txt" }, &mut name);
                match fs.create(dir, &name[..n], folder) {
                    Ok(i) => {
                        self.sel = Some(fs.handle(i));
                        self.rename = Some(Rename { target: fs.handle(i), name, n });
                    }
                    Err(e) => self.msg = e,
                }
            }
            (Act::Paste, _) => match self.clip.and_then(|(r, copy)| Some((fs.get(r)?, copy))) {
                Some((i, copy)) => {
                    if !copy && (system(fs, i) || fs.inside(cwd, i)) { self.msg = "in use"; return }
                    if !copy && fs.n[i].parent == dir { self.clip = None; return }
                    let old_name = { let mut b = [0; NAME]; let l = fs.name(i).len(); b[..l].copy_from_slice(fs.name(i)); (b, l) };
                    let mut name = [0; NAME];
                    let n = free_name(fs, dir, &old_name.0[..old_name.1], &mut name);
                    let r = fs.transfer(dir, i, &name[..n], copy);
                    if !copy && r.is_ok() { self.clip = None }
                    self.msg = r.err().unwrap_or("pasted");
                }
                None => self.msg = "clipboard is empty",
            },
            (Act::Open, Some(i)) => self.open(fs, i),
            (Act::Cut | Act::Copy, Some(i)) => {
                self.clip = Some((fs.handle(i), act == Act::Copy));
                self.msg = if act == Act::Copy { "copied" } else { "cut" };
            }
            (Act::Rename, Some(i)) => {
                if system(fs, i) { self.msg = "system folder cannot be renamed"; return }
                let mut name = [0; NAME];
                let n = fs.name(i).len();
                name[..n].copy_from_slice(fs.name(i));
                self.rename = Some(Rename { target: fs.handle(i), name, n });
            }
            (Act::Delete, Some(i)) => {
                if system(fs, i) { self.msg = "system folder cannot be deleted" }
                else if fs.inside(cwd, i) { self.msg = "in use by Terminal" }
                else { fs.remove(i); self.sel = None; self.msg = "deleted" }
            }
            _ => self.msg = "select an item first",
        }
    }

    fn finish_rename(&mut self, fs: &mut Fs, ok: bool) {
        let Some(r) = self.rename.take() else { return };
        let Some(i) = fs.get(r.target) else { return };
        let new = &r.name[..r.n];
        if !ok || new == fs.name(i) { return }
        let parent = fs.n[i].parent;
        let res = if new.is_empty() || new.contains(&b'/') || new == b"." || new == b".." {
            Err("invalid name")
        } else if fs.child(parent, new).is_some() {
            Err("name already exists")
        } else {
            fs.transfer(parent, i, new, false)
        };
        self.msg = res.err().unwrap_or("renamed");
    }

    pub fn key(&mut self, fs: &mut Fs, cwd: usize, r: Rect, k: Key) {
        if let Some(mut n) = self.rename {
            match k {
                Key::Char(c) if n.n < NAME => { n.name[n.n] = c; n.n += 1; self.rename = Some(n) }
                Key::Back => { n.n = n.n.saturating_sub(1); self.rename = Some(n) }
                Key::Enter => self.finish_rename(fs, true),
                Key::Esc => self.finish_rename(fs, false),
                _ => {}
            }
            return;
        }
        let l = layout(r);
        let mut e = [0; NODES];
        let n = list(fs, self.dir(fs), &mut e);
        let at = self.sel.and_then(|s| fs.get(s)).and_then(|s| e[..n].iter().position(|&i| i == s));
        match k {
            Key::Up | Key::Down | Key::Left | Key::Right if n > 0 && self.view.is_none() => {
                let next = match (at, k) {
                    (Some(a), Key::Up) => a.saturating_sub(l.cols),
                    (Some(a), Key::Down) => (a + l.cols).min(n - 1),
                    (Some(a), Key::Left) => a.saturating_sub(1),
                    (Some(a), _) => (a + 1).min(n - 1),
                    (None, _) => 0,
                };
                self.sel = Some(fs.handle(e[next]));
                let row = next / l.cols;
                self.top = self.top.clamp(row.saturating_sub(l.rows - 1), row);
            }
            Key::Enter => self.act(fs, cwd, Act::Open),
            Key::Back => self.act(fs, cwd, Act::Up),
            Key::Del => self.act(fs, cwd, Act::Delete),
            Key::Cancel => self.act(fs, cwd, Act::Copy),
            Key::Cut => self.act(fs, cwd, Act::Cut),
            Key::Paste => self.act(fs, cwd, Act::Paste),
            Key::Esc => { self.view = None; self.sel = None }
            _ => {}
        }
    }

    /// The node at the pointer in the grid.
    fn item_at(&self, fs: &Fs, l: &Layout, m: (usize, usize)) -> Option<usize> {
        if self.view.is_some() { return None }
        let mut e = [0; NODES];
        let n = list(fs, self.dir(fs), &mut e);
        e[..n].iter().skip(self.top * l.cols).take(l.rows * l.cols).enumerate()
            .find(|&(k, _)| hit(m, cell(l, k))).map(|(_, &i)| i)
    }

    /// Where a drag released at `m` would put `item`.
    fn drop_target(&self, fs: &Fs, l: &Layout, m: (usize, usize), item: usize) -> Option<usize> {
        let dir = self.dir(fs);
        let target = if let Some(k) = (0..PLACES.len()).find(|&k| hit(m, place_rect(l, k))) {
            fs.resolve(ROOT, PLACES[k].2)
        } else if hit(m, l.up) {
            Some(fs.n[dir].parent)
        } else {
            self.item_at(fs, l, m)
        };
        target.filter(|&t| fs.n[t].dir && t != item && t != fs.n[item].parent && !fs.inside(t, item))
    }

    pub fn press(&mut self, fs: &mut Fs, cwd: usize, r: Rect, m: (usize, usize), now: u32) {
        if self.rename.is_some() {
            let (_, _, cancel, ok) = dialog(r);
            if hit(m, ok) { self.finish_rename(fs, true) } else if hit(m, cancel) { self.finish_rename(fs, false) }
            return;
        }
        let l = layout(r);
        if let Some(k) = (0..PLACES.len()).find(|&k| hit(m, place_rect(&l, k))) { return self.go(fs, k) }
        if hit(m, l.up) { return self.act(fs, cwd, Act::Up) }
        if self.view.is_some() || !hit(m, l.grid) { return }
        // Scrollbar: upper half pages up, lower half pages down.
        if m.0 >= l.grid.0 + l.grid.2 - 10 {
            let mut e = [0; NODES];
            let rows = list(fs, self.dir(fs), &mut e).div_ceil(l.cols);
            self.top = if m.1 < l.grid.1 + l.grid.3 / 2 { self.top.saturating_sub(l.rows) }
                else { (self.top + l.rows).min(rows.saturating_sub(l.rows)) };
            return;
        }
        match self.item_at(fs, &l, m) {
            Some(i) => {
                let item = fs.handle(i);
                let double = self.last_click.is_some_and(|(r, t)| r == item && now.wrapping_sub(t) < 500);
                self.sel = Some(item);
                self.press = Some(Press { item, start: m, double });
                self.last_click = Some((item, now));
                self.msg = "";
            }
            None => { self.sel = None; self.msg = "" }
        }
    }

    /// Pointer moved with the button held. Returns true if the window changed.
    pub fn motion(&mut self, m: (usize, usize)) -> bool {
        let Some(p) = self.press else { return false };
        if self.drag.is_none() && (m.0.abs_diff(p.start.0) > 6 || m.1.abs_diff(p.start.1) > 6) { self.drag = Some(p.item) }
        self.drag.is_some()
    }

    pub fn release(&mut self, fs: &mut Fs, cwd: usize, r: Option<Rect>, m: (usize, usize)) {
        let Some(p) = self.press.take() else { return };
        let dragged = self.drag.take();
        let Some(i) = fs.get(p.item) else { return };
        match (dragged, r) {
            (Some(_), Some(r)) => {
                if let Some(t) = self.drop_target(fs, &layout(r), m, i) { self.move_into(fs, cwd, i, t) }
            }
            (None, _) if p.double => { self.last_click = None; self.open(fs, i) }
            _ => {}
        }
    }

    /// Selects whatever is under a right click and lists the matching menu entries.
    pub fn context(&mut self, fs: &Fs, r: Rect, m: (usize, usize)) -> &'static [Act] {
        let l = layout(r);
        if self.rename.is_some() || self.view.is_some() || !hit(m, l.grid) { return &[] }
        match self.item_at(fs, &l, m) {
            Some(i) => {
                self.sel = Some(fs.handle(i));
                &[Act::Open, Act::Cut, Act::Copy, Act::Rename, Act::Delete]
            }
            None => {
                self.sel = None;
                &[Act::NewFolder, Act::NewFile, Act::Paste, Act::Up]
            }
        }
    }

    pub fn draw(&self, fs: &Fs, c: &mut Canvas, r: Rect, mouse: (usize, usize)) {
        let l = layout(r);
        let dir = self.dir(fs);
        let dragged = self.drag.and_then(|d| fs.get(d));
        let target = dragged.and_then(|d| self.drop_target(fs, &l, mouse, d));

        c.rect(l.side.0, l.side.1, l.side.2, l.side.3.saturating_sub(14), LOW);
        for (k, &(name, icon, path)) in PLACES.iter().enumerate() {
            let p = place_rect(&l, k);
            let node = fs.resolve(ROOT, path);
            let active = node == Some(dir);
            if target.is_some() && node == target && hit(mouse, p) { c.round(p, 17, PRIMARY) }
            else if active { c.round(p, 17, PRIMARY_CONTAINER) }
            c.icon(p.0 + 10, p.1 + 7, 20, icon, if active { ON_CONTAINER } else { ACCENT });
            c.text(p.0 + 38, p.1 + 6, p.0 + p.2, name, if active { ON_CONTAINER } else { ON_VARIANT });
        }

        icon_button(c, l.up, icons::UP, if target.is_some() && hit(mouse, l.up) { PRIMARY } else { HIGH }, ON_SURFACE);
        c.round(l.path, 16, HIGH);
        let shown = self.view.and_then(|v| fs.get(v)).unwrap_or(dir);
        let mut p = [0; 256];
        let n = fs.path(shown, &mut p);
        c.icon(l.path.0 + 10, l.path.1 + 6, 20, if fs.n[shown].dir { icons::FOLDER } else { icons::FILE }, ACCENT);
        c.text(l.path.0 + 38, l.path.1 + 5, l.path.0 + l.path.2 - 8, &p[..n], ON_SURFACE);

        let g = l.grid;
        if let Some(i) = self.view.and_then(|v| fs.get(v)) {
            card(c, (g.0, g.1, g.2, g.3), LOW);
            let mut y = g.1 + 10;
            for line in fs.n[i].data[..fs.n[i].len].split(|&b| b == b'\n') {
                if y + LH > g.1 + g.3 { break }
                c.text(g.0 + 14, y, g.0 + g.2 - 10, line, ON_SURFACE);
                y += LH;
            }
        } else {
            let mut e = [0; NODES];
            let count = list(fs, dir, &mut e);
            let cut = self.clip.filter(|c| !c.1).and_then(|c| fs.get(c.0));
            for (k, &i) in e[..count].iter().skip(self.top * l.cols).take(l.rows * l.cols).enumerate() {
                let b = cell(&l, k);
                let node = &fs.n[i];
                if target == Some(i) && hit(mouse, b) { c.round(b, 12, PRIMARY) }
                else if self.sel.and_then(|s| fs.get(s)) == Some(i) { c.round(b, 12, PRIMARY_CONTAINER) }
                let mut color = if node.dir { ACCENT } else { ON_VARIANT };
                if cut == Some(i) || dragged == Some(i) { color = OUTLINE_VAR }
                c.icon(b.0 + (b.2 - 48) / 2, b.1 + 10, 48, if node.dir { icons::FOLDER } else { icons::FILE }, color);
                let name = fs.name(i);
                let width = text_width(name);
                let x = b.0 + b.2.saturating_sub(width).max(8) / 2;
                if width + 8 <= b.2 {
                    c.text(x, b.1 + 62, b.0 + b.2, name, ON_SURFACE);
                } else {
                    let end = c.text(b.0 + 4, b.1 + 62, b.0 + b.2 - 14, name, ON_SURFACE);
                    c.text(end, b.1 + 62, b.0 + b.2, b"..", ON_SURFACE);
                }
            }
            if count == 0 {
                c.icon(g.0 + g.2 / 2 - 24, g.1 + g.3 / 2 - 48, 48, icons::FOLDER, OUTLINE_VAR);
                let s = b"Empty folder - right-click to add";
                c.text(g.0 + g.2.saturating_sub(text_width(s)) / 2, g.1 + g.3 / 2 + 8, g.0 + g.2, s, OUTLINE);
            }
            let rows = count.div_ceil(l.cols);
            if rows > l.rows {
                let h = (g.3 * l.rows / rows).max(24);
                c.round((g.0 + g.2 - 6, g.1, 6, g.3), 3, HIGH);
                c.round((g.0 + g.2 - 6, g.1 + (g.3 - h) * self.top / (rows - l.rows), 6, h), 3, OUTLINE);
            }
        }

        let y = r.1 + r.3 - 28;
        let mut e = [0; NODES];
        let count = list(fs, dir, &mut e) as u32;
        let status = if self.msg.is_empty() { Text::new().n(count).s(b" item(s)") } else { Text::new().s(self.msg.as_bytes()) };
        c.icon(l.grid.0 + 6, y + 1, 20, icons::INFO, OUTLINE);
        c.text(l.grid.0 + 32, y, l.grid.0 + l.grid.2, status.get(), if self.msg.is_empty() { OUTLINE } else { ACCENT });

        if let Some(n) = &self.rename {
            c.tint(r, 0, 130);
            let (panel, field, cancel, ok) = dialog(r);
            c.round(panel, 22, HIGHEST);
            c.icon(panel.0 + 16, panel.1 + 14, 20, icons::RENAME, ACCENT);
            c.text(panel.0 + 44, panel.1 + 13, panel.0 + panel.2, b"Name", ON_SURFACE);
            c.round(field, 8, ACCENT);
            c.round((field.0 + 2, field.1 + 2, field.2 - 4, field.3 - 4), 7, SURFACE);
            let x = c.text(field.0 + 12, field.1 + 8, field.0 + field.2 - 10, &n.name[..n.n], ON_SURFACE);
            c.rect(x + 1, field.1 + 10, 2, 18, ACCENT);
            button(c, cancel, icons::CLOSE, b"Cancel", false);
            button(c, ok, icons::CHECK, b"OK", true);
        }
    }

    /// The icon that follows the pointer during a drag.
    pub fn draw_ghost(&self, fs: &Fs, c: &mut Canvas, m: (usize, usize)) {
        let Some(i) = self.drag.and_then(|d| fs.get(d)) else { return };
        let name = fs.name(i);
        let r = (m.0 + 12, m.1 + 12, 48 + text_width(name), 36);
        c.round(r, 18, PRIMARY_CONTAINER);
        c.icon(r.0 + 12, r.1 + 8, 20, if fs.n[i].dir { icons::FOLDER } else { icons::FILE }, ON_CONTAINER);
        c.text(r.0 + 38, r.1 + 7, r.0 + r.2, name, ON_CONTAINER);
    }
}
