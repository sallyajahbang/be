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
pub enum Act { Open, Cut, Copy, Paste, Rename, Delete, NewFolder, NewFile, Up, SelectAll }

/// A set of nodes: the generation of each chosen slot, 0 for the others.
#[derive(Clone, Copy)]
struct Set([u32; NODES]);

impl Set {
    const EMPTY: Set = Set([0; NODES]);
    fn has(&self, fs: &Fs, i: usize) -> bool { self.0[i] != 0 && fs.get(Ref(i, self.0[i])).is_some() }
    fn add(&mut self, fs: &Fs, i: usize) { self.0[i] = fs.n[i].gen }
    fn count(&self, fs: &Fs) -> usize { (0..NODES).filter(|&i| self.has(fs, i)).count() }
    fn one(fs: &Fs, i: usize) -> Set { let mut s = Set::EMPTY; s.add(fs, i); s }
}

#[derive(Clone, Copy)]
struct Press { item: Ref, start: (usize, usize), double: bool, collapse: bool }

/// A selection rectangle being dragged over empty space.
#[derive(Clone, Copy)]
struct Band { start: (usize, usize), end: (usize, usize), base: Set }

impl Band {
    fn rect(&self) -> Rect {
        let (a, b) = (self.start, self.end);
        (a.0.min(b.0), a.1.min(b.1), a.0.abs_diff(b.0) + 1, a.1.abs_diff(b.1) + 1)
    }
}

#[derive(Clone, Copy)]
struct Rename { target: Ref, name: [u8; NAME], n: usize }

pub struct Files {
    dir: Ref,
    sel: Set,
    /// Where a Shift selection starts, and the item the keyboard moves from.
    anchor: Option<Ref>,
    focus: Option<Ref>,
    view: Option<Ref>,
    top: usize,
    /// Cut or copied items; true for copy.
    clip: Option<(Set, bool)>,
    rename: Option<Rename>,
    press: Option<Press>,
    band: Option<Band>,
    pub drag: Option<Ref>,
    msg: Text,
    last_click: Option<(Ref, u32)>,
}

struct Layout { side: Rect, up: Rect, path: Rect, grid: Rect, cols: usize, rows: usize }

fn layout(r: Rect) -> Layout {
    let (x, y, w, h) = r;
    // A narrow window keeps only the place icons.
    let side = (x, y, if w < 560 { 48 } else { 168 }, h);
    let main = x + side.2 + 8;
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

/// `name`, or `name2`, `name3`... if it is taken in `dir`. Long names are shortened
/// to make room for the number, so the result never names an existing item.
fn free_name(fs: &Fs, dir: usize, base: &[u8], out: &mut [u8; NAME]) -> Option<usize> {
    let len = base.len().min(NAME);
    out[..len].copy_from_slice(&base[..len]);
    if fs.child(dir, &out[..len]).is_none() { return Some(len) }
    // Insert the number before the extension (a very long one counts as part of the name).
    let dot = base.iter().rposition(|&c| c == b'.').filter(|&d| d > 0 && base.len() - d <= 8).unwrap_or(base.len());
    let ext = &base[dot..];
    for k in 2..200 {
        let digits = Text::new().n(k).get().len();
        let stem = dot.min(NAME - ext.len() - digits);
        let t = Text::new().s(&base[..stem]).n(k).s(ext);
        if fs.child(dir, t.get()).is_none() {
            out[..t.get().len()].copy_from_slice(t.get());
            return Some(t.get().len());
        }
    }
    None
}

fn say(s: &str) -> Text { Text::new().s(s.as_bytes()) }

/// "3 items moved"
fn tally(n: usize, what: &str) -> Text {
    Text::new().n(n as u32).s(if n == 1 { b" item " } else { b" items " }).s(what.as_bytes())
}

fn overlaps(a: Rect, b: Rect) -> bool {
    a.0 < b.0 + b.2 && b.0 < a.0 + a.2 && a.1 < b.1 + b.3 && b.1 < a.1 + a.3
}

impl Files {
    pub fn new(fs: &Fs, dir: usize) -> Files {
        Files { dir: fs.handle(dir), sel: Set::EMPTY, anchor: None, focus: None, view: None, top: 0, clip: None,
            rename: None, press: None, band: None, drag: None, msg: Text::new(), last_click: None }
    }

    fn dir(&self, fs: &Fs) -> usize { fs.get(self.dir).unwrap_or(ROOT) }

    /// Drops references to items that were removed elsewhere.
    pub fn validate(&mut self, fs: &Fs) {
        if fs.get(self.dir).is_none() { self.dir = fs.handle(ROOT) }
        let dir = self.dir(fs);
        for i in 0..NODES {
            if self.sel.0[i] != 0 && !(self.sel.has(fs, i) && fs.n[i].parent == dir) { self.sel.0[i] = 0 }
        }
        if self.view.is_some_and(|r| fs.get(r).is_none()) { self.view = None }
        if self.clip.is_some_and(|(s, _)| s.count(fs) == 0) { self.clip = None }
        if self.rename.is_some_and(|n| fs.get(n.target).is_none()) { self.rename = None }
        if self.drag.is_some_and(|r| fs.get(r).is_none()) { self.drag = None }
    }

    fn enter(&mut self, fs: &Fs, dir: usize) {
        self.dir = fs.handle(dir);
        self.clear_selection();
        self.view = None;
        self.top = 0;
        self.msg = Text::new();
    }

    fn clear_selection(&mut self) {
        self.sel = Set::EMPTY;
        self.anchor = None;
        self.focus = None;
    }

    fn select_only(&mut self, fs: &Fs, i: usize) {
        self.sel = Set::one(fs, i);
        self.anchor = Some(fs.handle(i));
        self.focus = self.anchor;
    }

    /// Selects everything from the anchor to `i` in the order shown.
    fn select_to(&mut self, fs: &Fs, i: usize) {
        let mut e = [0; NODES];
        let n = list(fs, self.dir(fs), &mut e);
        let at = |k: usize| e[..n].iter().position(|&x| x == k);
        let from = self.anchor.and_then(|a| fs.get(a)).and_then(at);
        let (Some(from), Some(to)) = (from, at(i)) else { return self.select_only(fs, i) };
        self.sel = Set::EMPTY;
        for &k in &e[from.min(to)..=from.max(to)] { self.sel.add(fs, k) }
        self.focus = Some(fs.handle(i));
    }

    /// The selected item, if exactly one is selected.
    fn single(&self, fs: &Fs) -> Option<usize> {
        (self.sel.count(fs) == 1).then(|| (0..NODES).find(|&i| self.sel.has(fs, i))).flatten()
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
            _ => self.msg = say("folder not found"),
        }
    }

    fn open(&mut self, fs: &Fs, i: usize) {
        if fs.n[i].dir { self.enter(fs, i) } else { self.view = Some(fs.handle(i)) }
    }

    fn move_selection(&mut self, fs: &mut Fs, cwd: usize, dir: usize) {
        let items = self.sel;
        let (mut moved, mut problem) = (0, None);
        for i in 0..NODES {
            if !items.has(fs, i) || i == dir || fs.n[i].parent == dir { continue }
            let result = if system(fs, i) {
                Err("system folder cannot be moved")
            } else if fs.inside(cwd, i) {
                Err("in use by Terminal")
            } else if fs.child(dir, fs.name(i)).is_some() {
                Err("name already exists there")
            } else {
                // "." relative to `dir` means "into `dir`".
                fs.transfer(dir, i, b".", false)
            };
            match result { Ok(()) => moved += 1, Err(e) => problem = Some(e) }
        }
        self.msg = match problem { Some(e) => say(e), None => tally(moved, "moved") };
        self.clear_selection();
    }

    fn paste(&mut self, fs: &mut Fs, cwd: usize) {
        let dir = self.dir(fs);
        let Some((items, copy)) = self.clip else { self.msg = say("clipboard is empty"); return };
        // Slots to paste are fixed up front: copies made here are not in the set.
        let sources: [bool; NODES] = core::array::from_fn(|i| items.has(fs, i));
        let (mut done, mut problem, mut left, mut pasted) = (0, None, Set::EMPTY, Set::EMPTY);
        for i in 0..NODES {
            if !sources[i] || fs.get(Ref(i, items.0[i])).is_none() { continue }
            if !copy && fs.n[i].parent == dir { continue }
            let result = if !copy && (system(fs, i) || fs.inside(cwd, i)) {
                Err("in use")
            } else {
                let mut old = [0; NAME];
                let l = fs.name(i).len();
                old[..l].copy_from_slice(fs.name(i));
                let mut name = [0; NAME];
                match free_name(fs, dir, &old[..l], &mut name) {
                    Some(n) => fs.transfer(dir, i, &name[..n], copy).map(|()| fs.child(dir, &name[..n])),
                    None => Err("no free name"),
                }
            };
            match result {
                Ok(new) => { done += 1; if let Some(k) = new { pasted.add(fs, k) } }
                Err(e) => { problem = Some(e); left.add(fs, i) }
            }
        }
        if !copy { self.clip = (left.count(fs) > 0).then_some((left, false)) }
        self.sel = pasted;
        self.msg = match problem { Some(e) => say(e), None => tally(done, "pasted") };
    }

    pub fn act(&mut self, fs: &mut Fs, cwd: usize, act: Act) {
        self.msg = Text::new();
        let dir = self.dir(fs);
        let count = self.sel.count(fs);
        match act {
            Act::Up => {
                if self.view.take().is_none() { let p = fs.n[dir].parent; self.enter(fs, p) }
            }
            Act::NewFolder | Act::NewFile => {
                self.view = None;
                let folder = act == Act::NewFolder;
                let mut name = [0; NAME];
                let Some(n) = free_name(fs, dir, if folder { b"folder" } else { b"file.txt" }, &mut name) else { return };
                match fs.create(dir, &name[..n], folder) {
                    Ok(i) => {
                        self.select_only(fs, i);
                        self.rename = Some(Rename { target: fs.handle(i), name, n });
                    }
                    Err(e) => self.msg = say(e),
                }
            }
            Act::Paste => self.paste(fs, cwd),
            Act::SelectAll => {
                if self.view.is_some() { return }
                for i in fs.children(dir) { self.sel.add(fs, i) }
                self.msg = tally(self.sel.count(fs), "selected");
            }
            _ if count == 0 => self.msg = say("select an item first"),
            Act::Open => {
                let focus = self.focus.and_then(|r| fs.get(r)).filter(|&i| self.sel.has(fs, i));
                if let Some(i) = focus.or_else(|| self.single(fs)) { self.open(fs, i) }
            }
            Act::Cut | Act::Copy => {
                self.clip = Some((self.sel, act == Act::Copy));
                self.msg = tally(count, if act == Act::Copy { "copied" } else { "cut" });
            }
            Act::Rename => {
                let Some(i) = self.single(fs) else { self.msg = say("rename works on one item"); return };
                if system(fs, i) { self.msg = say("system folder cannot be renamed"); return }
                let mut name = [0; NAME];
                let n = fs.name(i).len();
                name[..n].copy_from_slice(fs.name(i));
                self.rename = Some(Rename { target: fs.handle(i), name, n });
            }
            Act::Delete => {
                let items = self.sel;
                let (mut done, mut problem) = (0, None);
                for i in 0..NODES {
                    if !items.has(fs, i) { continue }
                    if system(fs, i) { problem = Some("system folder cannot be deleted") }
                    else if fs.inside(cwd, i) { problem = Some("in use by Terminal") }
                    else { fs.remove(i); done += 1 }
                }
                self.clear_selection();
                self.msg = match problem { Some(e) => say(e), None => tally(done, "deleted") };
            }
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
        self.msg = say(res.err().unwrap_or("renamed"));
    }

    pub fn key(&mut self, fs: &mut Fs, cwd: usize, r: Rect, k: Key, shift: bool) {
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
        let at = self.focus.and_then(|s| fs.get(s)).and_then(|s| e[..n].iter().position(|&i| i == s));
        match k {
            Key::Up | Key::Down | Key::Left | Key::Right if n > 0 && self.view.is_none() => {
                let next = match (at, k) {
                    (Some(a), Key::Up) => a.saturating_sub(l.cols),
                    (Some(a), Key::Down) => (a + l.cols).min(n - 1),
                    (Some(a), Key::Left) => a.saturating_sub(1),
                    (Some(a), _) => (a + 1).min(n - 1),
                    (None, _) => 0,
                };
                if shift { self.select_to(fs, e[next]) } else { self.select_only(fs, e[next]) }
                let row = next / l.cols;
                self.top = self.top.clamp(row.saturating_sub(l.rows - 1), row);
            }
            Key::Enter => self.act(fs, cwd, Act::Open),
            Key::Back => self.act(fs, cwd, Act::Up),
            Key::Del => self.act(fs, cwd, Act::Delete),
            Key::Cancel => self.act(fs, cwd, Act::Copy),
            Key::Cut => self.act(fs, cwd, Act::Cut),
            Key::Paste => self.act(fs, cwd, Act::Paste),
            Key::SelectAll => self.act(fs, cwd, Act::SelectAll),
            Key::Esc => { self.view = None; self.clear_selection() }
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

    /// Where a drag released at `m` would put the selection.
    fn drop_target(&self, fs: &Fs, l: &Layout, m: (usize, usize)) -> Option<usize> {
        let dir = self.dir(fs);
        let target = if let Some(k) = (0..PLACES.len()).find(|&k| hit(m, place_rect(l, k))) {
            fs.resolve(ROOT, PLACES[k].2)
        } else if hit(m, l.up) {
            Some(fs.n[dir].parent)
        } else {
            self.item_at(fs, l, m)
        };
        target.filter(|&t| fs.n[t].dir && t != dir && !(0..NODES).any(|i| self.sel.has(fs, i) && fs.inside(t, i)))
    }

    #[allow(clippy::too_many_arguments)]
    pub fn press(&mut self, fs: &mut Fs, cwd: usize, r: Rect, m: (usize, usize), now: u32, shift: bool, ctrl: bool) {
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
        self.msg = Text::new();
        let Some(i) = self.item_at(fs, &l, m) else {
            // Empty space: start a selection rectangle; Ctrl adds to what is selected.
            if !ctrl { self.clear_selection() }
            self.band = Some(Band { start: m, end: m, base: self.sel });
            return;
        };
        let item = fs.handle(i);
        let double = !shift && !ctrl && self.last_click.is_some_and(|(r, t)| r == item && now.wrapping_sub(t) < 500);
        self.last_click = Some((item, now));
        let mut collapse = false;
        if ctrl {
            let on = !self.sel.has(fs, i);
            self.sel.0[i] = if on { item.1 } else { 0 };
            self.anchor = Some(item);
            self.focus = Some(item);
            if !on { return }
        } else if shift {
            self.select_to(fs, i);
        } else if self.sel.has(fs, i) {
            // Keep the group so it can be dragged; a plain click narrows it on release.
            self.focus = Some(item);
            collapse = true;
        } else {
            self.select_only(fs, i);
        }
        self.press = Some(Press { item, start: m, double, collapse });
    }

    /// Pointer moved with the button held. Returns true if the window changed.
    pub fn motion(&mut self, fs: &Fs, r: Rect, m: (usize, usize)) -> bool {
        if let Some(mut band) = self.band {
            let l = layout(r);
            let g = l.grid;
            band.end = (m.0.clamp(g.0, g.0 + g.2.saturating_sub(1)), m.1.clamp(g.1, g.1 + g.3.saturating_sub(1)));
            self.band = Some(band);
            let mut e = [0; NODES];
            let n = list(fs, self.dir(fs), &mut e);
            self.sel = band.base;
            for (k, &i) in e[..n].iter().skip(self.top * l.cols).take(l.rows * l.cols).enumerate() {
                if overlaps(band.rect(), cell(&l, k)) { self.sel.add(fs, i) }
            }
            return true;
        }
        let Some(p) = self.press else { return false };
        if self.drag.is_none() && (m.0.abs_diff(p.start.0) > 6 || m.1.abs_diff(p.start.1) > 6) { self.drag = Some(p.item) }
        self.drag.is_some()
    }

    pub fn release(&mut self, fs: &mut Fs, cwd: usize, r: Option<Rect>, m: (usize, usize)) {
        self.band = None;
        let Some(p) = self.press.take() else { return };
        let dragged = self.drag.take();
        let Some(i) = fs.get(p.item) else { return };
        match (dragged, r) {
            (Some(_), Some(r)) => {
                if let Some(t) = self.drop_target(fs, &layout(r), m) { self.move_selection(fs, cwd, t) }
            }
            (None, _) if p.double => { self.last_click = None; self.select_only(fs, i); self.open(fs, i) }
            (None, _) if p.collapse => self.select_only(fs, i),
            _ => {}
        }
    }

    /// Selects whatever is under a right click and lists the matching menu entries.
    pub fn context(&mut self, fs: &Fs, r: Rect, m: (usize, usize)) -> &'static [Act] {
        let l = layout(r);
        if self.rename.is_some() || self.view.is_some() || !hit(m, l.grid) { return &[] }
        match self.item_at(fs, &l, m) {
            Some(i) => {
                if !self.sel.has(fs, i) { self.select_only(fs, i) }
                if self.sel.count(fs) > 1 { &[Act::Cut, Act::Copy, Act::Delete] }
                else { &[Act::Open, Act::Cut, Act::Copy, Act::Rename, Act::Delete] }
            }
            None => {
                self.clear_selection();
                &[Act::NewFolder, Act::NewFile, Act::Paste, Act::SelectAll, Act::Up]
            }
        }
    }

    pub fn draw(&self, fs: &Fs, c: &mut Canvas, r: Rect, mouse: (usize, usize)) {
        let l = layout(r);
        let dir = self.dir(fs);
        let dragged = self.drag.and_then(|d| fs.get(d));
        let target = dragged.and_then(|_| self.drop_target(fs, &l, mouse));

        c.veil((l.side.0 + 4, l.side.1 + 4, l.side.2 - 4, l.side.3.saturating_sub(12)), 12, LOW, 150);
        for (k, &(name, icon, path)) in PLACES.iter().enumerate() {
            let p = place_rect(&l, k);
            let node = fs.resolve(ROOT, path);
            let active = node == Some(dir);
            if target.is_some() && node == target && hit(mouse, p) { c.round(p, 17, PRIMARY) }
            else if active { c.round(p, 17, PRIMARY_CONTAINER) }
            c.icon(p.0 + 10, p.1 + 7, 20, icon, if active { ON_CONTAINER } else { ACCENT });
            if l.side.2 > 100 { c.text(p.0 + 38, p.1 + 6, p.0 + p.2, name, if active { ON_CONTAINER } else { ON_VARIANT }); }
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
            c.veil(g, 14, LOW, 180);
            let mut y = g.1 + 10;
            for mut line in fs.n[i].data[..fs.n[i].len].split(|&b| b == b'\n') {
                // Wrap to the window width.
                loop {
                    if y + LH > g.1 + g.3 { break }
                    let (mut n, mut px) = (0, 0);
                    while n < line.len() && (n == 0 || px + text_width(&line[n..n + 1]) + 28 <= g.2) {
                        px += text_width(&line[n..n + 1]);
                        n += 1;
                    }
                    c.text(g.0 + 14, y, g.0 + g.2 - 10, &line[..n], ON_SURFACE);
                    y += LH;
                    line = &line[n..];
                    if line.is_empty() { break }
                }
            }
        } else {
            let mut e = [0; NODES];
            let count = list(fs, dir, &mut e);
            let cut = self.clip.filter(|c| !c.1).map(|c| c.0);
            for (k, &i) in e[..count].iter().skip(self.top * l.cols).take(l.rows * l.cols).enumerate() {
                let b = cell(&l, k);
                let node = &fs.n[i];
                if target == Some(i) && hit(mouse, b) { c.round(b, 12, PRIMARY) }
                else if self.sel.has(fs, i) { c.veil(b, 12, PRIMARY_CONTAINER, 230) }
                let mut color = if node.dir { ACCENT } else { ON_VARIANT };
                if cut.is_some_and(|s| s.has(fs, i)) || (dragged.is_some() && self.sel.has(fs, i)) { color = OUTLINE_VAR }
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
                let s: &[u8] = if g.2 > 320 { b"Empty folder - right-click to add" } else { b"Empty folder" };
                c.text(g.0 + g.2.saturating_sub(text_width(s)) / 2, g.1 + g.3 / 2 + 8, g.0 + g.2, s, OUTLINE);
            }
            let rows = count.div_ceil(l.cols);
            if rows > l.rows {
                let h = (g.3 * l.rows / rows).max(24);
                c.round((g.0 + g.2 - 6, g.1, 6, g.3), 3, HIGH);
                c.round((g.0 + g.2 - 6, g.1 + (g.3 - h) * self.top / (rows - l.rows), 6, h), 3, OUTLINE);
            }
        }

        if let Some(band) = &self.band {
            let b = band.rect();
            c.veil(b, 0, ACCENT, 60);
            for edge in [(b.0, b.1, b.2, 1), (b.0, b.1 + b.3 - 1, b.2, 1), (b.0, b.1, 1, b.3), (b.0 + b.2 - 1, b.1, 1, b.3)] {
                c.rect(edge.0, edge.1, edge.2, edge.3, ACCENT);
            }
        }

        let y = r.1 + r.3 - 28;
        let mut e = [0; NODES];
        let count = list(fs, dir, &mut e) as u32;
        let quiet = self.msg.get().is_empty();
        let chosen = self.sel.count(fs) as u32;
        let status = if !quiet { self.msg }
            else if chosen > 1 { Text::new().n(chosen).s(b" of ").n(count).s(b" selected") }
            else { Text::new().n(count).s(b" item(s)") };
        c.icon(l.grid.0 + 6, y + 1, 20, icons::INFO, OUTLINE);
        c.text(l.grid.0 + 32, y, l.grid.0 + l.grid.2, status.get(), if quiet { OUTLINE } else { ACCENT });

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
        let many = self.sel.count(fs);
        let label = if many > 1 { tally(many, "") } else { Text::new().s(fs.name(i)) };
        let name = label.get();
        let r = (m.0 + 12, m.1 + 12, 48 + text_width(name), 36);
        c.round(r, 18, PRIMARY_CONTAINER);
        c.icon(r.0 + 12, r.1 + 8, 20, if fs.n[i].dir { icons::FOLDER } else { icons::FILE }, ON_CONTAINER);
        c.text(r.0 + 38, r.1 + 7, r.0 + r.2, name, ON_CONTAINER);
    }
}
