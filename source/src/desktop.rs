//! Window manager, dock and context menus.
use crate::files::{Act, Files, FOLDERS};
use crate::gfx::*;
use crate::icons;
use crate::shell::Shell;
use crate::tasks::{self, Stats};
use crate::term::Term;
use crate::theme::*;
use crate::ui::*;
use crate::Key;

const TERM: usize = 0;
const FILES: usize = 1;
const TASKS: usize = 2;
pub const APPS: usize = 3;
const NAMES: [&[u8]; APPS] = [b"Terminal", b"Files", b"Task Manager"];
const ICONS: [usize; APPS] = [icons::TERMINAL, icons::FILES, icons::TASKS];
const SIZE: [(usize, usize); APPS] = [(760, 500), (740, 480), (720, 542)];
const MIN: [(usize, usize); APPS] = [(360, 220), (420, 320), (420, 470)];
// Window edges being resized.
const LEFT: u8 = 1;
const RIGHT: u8 = 2;
const TOP: u8 = 4;
const BOTTOM: u8 = 8;
const TITLE: usize = 40;
/// Screen height reserved for the dock.
const DOCK: usize = 70;
const RADIUS: usize = 16;

#[derive(Clone, Copy)]
pub struct Window {
    pub open: bool,
    pub minimized: bool,
    maximized: bool,
    size: (usize, usize),
    /// Where the window was last; `None` until first opened, which centers it.
    pos: Option<(usize, usize)>,
}

#[derive(Clone, Copy, PartialEq)]
enum Fx { Open, Close, Switch, Resize(Rect) }

#[derive(Clone, Copy, PartialEq)]
enum Item { File(Act), Launch(usize), Minimize(usize), Maximize(usize), Close(usize) }

#[derive(Clone, Copy)]
struct Menu { x: usize, y: usize, items: [Item; 6], n: usize, hover: Option<usize> }

const MENU_W: usize = 210;
const ROW: usize = 34;

fn lerp(a: usize, b: usize, t: u32) -> usize { (a as isize + (b as isize - a as isize) * t as isize / 256) as usize }

pub struct Desktop {
    pub term: Term,
    pub shell: Shell,
    files: Files,
    pub win: [Window; APPS],
    order: [usize; APPS], // last = front
    pub mouse: (usize, usize),
    buttons: u8,
    drag: Option<(usize, usize, usize)>,
    /// Window, edges, its rectangle and the pointer when resizing began.
    resize: Option<(usize, u8, Rect, (usize, usize))>,
    pub shift: bool,
    pub ctrl: bool,
    menu: Option<Menu>,
    title_click: (usize, u32),
    pub task_sel: usize,
    pub stats: Stats,
    pub now: u32,
    pub display: &'static str,
    anim: Option<(usize, Fx, u32)>,
    reset_term: bool,
    w: usize,
    h: usize,
}

fn dock_slot(w: usize, h: usize, a: usize) -> Rect { ((w - APPS * 60) / 2 + a * 60 + 4, h - 62, 52, 52) }
fn dock_panel(w: usize, h: usize) -> Rect { ((w - APPS * 60) / 2 - 6, h - 66, APPS * 60 + 12, 60) }

/// Minimize, maximize and close buttons.
fn title_button(r: Rect, k: usize) -> Rect { ((r.0 + r.2 + k * 34).saturating_sub(108), r.1 + 5, 30, 30) }

fn content(r: Rect) -> Rect { (r.0, r.1 + TITLE, r.2, r.3.saturating_sub(TITLE)) }

impl Desktop {
    pub fn new(mut shell: Shell, w: usize, h: usize) -> Desktop {
        for name in FOLDERS { let _ = shell.fs.create(shell.cwd, name, true); }
        let mut term = Term::new(SIZE[TERM].0.min(w) - 24);
        term.print(b"SallyOS 0.7", PURPLE);
        term.print(b"  type help\n", DIM);
        shell.prompt(&mut term);
        let files = Files::new(shell.fs, shell.cwd);
        let closed = Window { open: false, minimized: false, maximized: false, size: (0, 0), pos: None };
        let mut win = [closed; APPS];
        for a in 0..APPS { win[a].size = SIZE[a] }
        Desktop { term, shell, files, win, order: [FILES, TASKS, TERM], mouse: (w / 2, h / 2), buttons: 0,
            drag: None, resize: None, shift: false, ctrl: false, menu: None, title_click: (APPS, 0), task_sel: TERM, stats: Stats::new(), now: 0, display: "",
            anim: None, reset_term: false, w, h }
    }

    pub fn app_name(a: usize) -> &'static [u8] { NAMES[a] }
    pub fn app_icon(a: usize) -> usize { ICONS[a] }
    pub fn status(&self, a: usize) -> &'static [u8] {
        match self.win[a] {
            w if !w.open => b"Closed",
            w if w.minimized => b"Minimized",
            _ => b"Running",
        }
    }

    fn visible(&self, a: usize) -> bool { self.win[a].open && !self.win[a].minimized }

    fn front(&self) -> Option<usize> { self.order.iter().rev().copied().find(|&a| self.visible(a)) }

    /// The window rectangle on screen.
    fn rect(&self, a: usize) -> Rect {
        if self.win[a].maximized { return (0, 0, self.w, self.h - DOCK) }
        let (w, h) = (self.win[a].size.0.min(self.w), self.win[a].size.1.min(self.h - DOCK));
        let (x, y) = self.win[a].pos.unwrap_or(((self.w - w) / 2, (self.h - DOCK - h) / 2));
        (x.min(self.w - 60), y.min(self.h - DOCK - TITLE), w, h)
    }

    /// Keeps the terminal grid the size of its window.
    fn fit_terminal(&mut self) {
        let r = self.rect(TERM);
        self.fit_terminal_to(r)
    }

    fn fit_terminal_to(&mut self, r: Rect) {
        self.term.width = r.2 - 24;
        self.term.visible = (r.3.saturating_sub(TITLE + 20) / LH).min(crate::term::ROWS);
    }

    /// True while frames are still needed, including the final one.
    pub fn animating(&mut self) -> bool {
        let Some((_, fx, start)) = self.anim else { return false };
        if self.now.wrapping_sub(start) >= duration(fx) { self.anim = None }
        true
    }

    fn raise(&mut self, app: usize) {
        if !self.visible(app) {
            self.anim = Some((app, Fx::Open, self.now));
        } else if self.front() != Some(app) {
            self.anim = Some((app, Fx::Switch, self.now));
        }
        if app == TERM && core::mem::take(&mut self.reset_term) {
            self.term.clear();
            self.shell.prompt(&mut self.term);
        }
        self.win[app].open = true;
        self.win[app].minimized = false;
        // Remember the centered position so the window reopens where it was.
        if self.win[app].pos.is_none() && !self.win[app].maximized {
            let r = self.rect(app);
            self.win[app].pos = Some((r.0, r.1));
        }
        let at = self.order.iter().position(|&a| a == app).unwrap_or(0);
        self.order[at..].rotate_left(1);
        if app == TERM { self.fit_terminal() }
    }

    fn minimize(&mut self, app: usize) {
        if !self.visible(app) { return }
        self.win[app].minimized = true;
        self.anim = Some((app, Fx::Close, self.now));
    }

    fn maximize(&mut self, app: usize) {
        let from = self.rect(app);
        self.raise(app);
        self.win[app].maximized = !self.win[app].maximized;
        self.anim = Some((app, Fx::Resize(from), self.now));
        if app == TERM { self.fit_terminal() }
    }

    fn close(&mut self, app: usize) {
        if !self.win[app].open { return }
        if app == TERM { self.reset_term = true }
        if !self.win[app].minimized { self.anim = Some((app, Fx::Close, self.now)) }
        self.win[app].open = false;
        self.win[app].minimized = false;
    }

    pub fn key(&mut self, k: Key) {
        if self.menu.take().is_some() && matches!(k, Key::Esc) { return }
        match k {
            Key::F(n) => return self.raise(n as usize),
            Key::Switch => {
                // Bring the bottom-most open window to the front.
                if let Some(a) = self.order.iter().copied().find(|&a| self.win[a].open) { self.raise(a) }
                return
            }
            Key::CloseWindow => { if let Some(a) = self.front() { self.close(a) } return }
            Key::Minimize => { if let Some(a) = self.front() { self.minimize(a) } return }
            Key::Maximize => { if let Some(a) = self.front() { self.maximize(a) } return }
            _ => {}
        }
        match self.front() {
            Some(TERM) => { self.fit_terminal(); self.shell.key(k, &mut self.term) }
            Some(FILES) => {
                let (r, cwd) = (content(self.rect(FILES)), self.shell.cwd);
                self.files.key(self.shell.fs, cwd, r, k, self.shift)
            }
            Some(TASKS) => match k {
                Key::Up => self.task_sel = self.task_sel.saturating_sub(1),
                Key::Down => self.task_sel = (self.task_sel + 1).min(APPS - 1),
                Key::Del => self.close(self.task_sel),
                _ => {}
            },
            _ => {}
        }
    }

    fn open_menu(&mut self, list: &[Item]) {
        if list.is_empty() { return }
        let mut items = [Item::Launch(0); 6];
        items[..list.len()].copy_from_slice(list);
        let height = list.len() * ROW + 12;
        let x = self.mouse.0.min(self.w - MENU_W);
        let y = if self.mouse.1 + height > self.h { self.mouse.1.saturating_sub(height) } else { self.mouse.1 };
        self.menu = Some(Menu { x, y, items, n: list.len(), hover: None });
    }

    fn menu_row(&self, m: &Menu) -> Option<usize> {
        let p = self.mouse;
        (hit(p, (m.x, m.y + 6, MENU_W, m.n * ROW))).then(|| (p.1 - m.y - 6) / ROW)
    }

    fn run(&mut self, item: Item) {
        match item {
            Item::File(act) => {
                let cwd = self.shell.cwd;
                self.files.act(self.shell.fs, cwd, act)
            }
            Item::Launch(a) => self.raise(a),
            Item::Minimize(a) => self.minimize(a),
            Item::Maximize(a) => self.maximize(a),
            Item::Close(a) => self.close(a),
        }
    }

    /// Topmost window under the pointer.
    fn window_at(&self, p: (usize, usize)) -> Option<usize> {
        self.order.iter().rev().copied().find(|&a| self.visible(a) && hit(p, self.rect(a)))
    }

    /// The window edge under the pointer: the topmost window wins.
    fn edge_at(&self, p: (usize, usize)) -> Option<(usize, u8)> {
        if hit(p, dock_panel(self.w, self.h)) { return None }
        for &a in self.order.iter().rev() {
            if !self.visible(a) { continue }
            let r = self.rect(a);
            let (x, y, w, h) = r;
            if !hit(p, (x.saturating_sub(6), y.saturating_sub(6), w + 12, h + 12)) { continue }
            if self.win[a].maximized { return None }
            let mut edges = 0;
            if p.0 < x + 6 { edges |= LEFT }
            if p.0 + 6 >= x + w { edges |= RIGHT }
            if p.1 < y + 4 { edges |= TOP }
            if p.1 + 6 >= y + h { edges |= BOTTOM }
            // The title buttons reach close to the top right corner.
            if (0..3).any(|k| hit(p, title_button(r, k))) { edges = 0 }
            return (edges != 0).then_some((a, edges));
        }
        None
    }

    pub fn cursor_kind(&self) -> u8 {
        let edges = match self.resize {
            Some(r) => r.1,
            None if self.menu.is_none() && self.buttons == 0 => self.edge_at(self.mouse).map_or(0, |e| e.1),
            None => 0,
        };
        match edges {
            0 => 0,
            LEFT | RIGHT => 1,
            TOP | BOTTOM => 2,
            e if e == LEFT | TOP || e == RIGHT | BOTTOM => 3,
            _ => 4,
        }
    }

    fn apply_resize(&mut self) {
        let Some((app, edges, (x, y, w, h), start)) = self.resize else { return };
        let (dx, dy) = (self.mouse.0 as isize - start.0 as isize, self.mouse.1 as isize - start.1 as isize);
        let (mut l, mut t) = (x as isize, y as isize);
        let (mut r, mut b) = (l + w as isize, t + h as isize);
        let (minw, minh) = (MIN[app].0.min(self.w) as isize, MIN[app].1.min(self.h - DOCK) as isize);
        let (sw, sh) = (self.w as isize, (self.h - DOCK) as isize);
        if edges & LEFT != 0 { l = (l + dx).min(r - minw).max(0) }
        if edges & RIGHT != 0 { r = (r + dx).min(r.max(sw)).max(l + minw) }
        if edges & TOP != 0 { t = (t + dy).min(b - minh).max(0) }
        if edges & BOTTOM != 0 { b = (b + dy).min(b.max(sh)).max(t + minh) }
        self.win[app].pos = Some((l as usize, t as usize));
        self.win[app].size = ((r - l) as usize, (b - t) as usize);
        if app == TERM { self.fit_terminal() }
    }

    /// `buttons` bit 0 is left, bit 1 is right. Returns true if the desktop must be redrawn.
    pub fn pointer(&mut self, dx: i32, dy: i32, buttons: u8) -> bool {
        let step = |v: usize, d: i32, max: usize| (v as i32 + d).clamp(0, max as i32 - 1) as usize;
        self.mouse = (step(self.mouse.0, dx, self.w), step(self.mouse.1, dy, self.h));
        let pressed = buttons & !self.buttons;
        let released = self.buttons & !buttons;
        self.buttons = buttons;
        let mut redraw = false;

        if released & 1 != 0 {
            self.drag = None;
            self.resize = None;
            let over = (self.window_at(self.mouse) == Some(FILES)).then(|| content(self.rect(FILES)));
            let cwd = self.shell.cwd;
            self.files.release(self.shell.fs, cwd, over, self.mouse);
            redraw = true;
        }
        if buttons & 1 != 0 && pressed == 0 {
            if self.resize.is_some() {
                self.apply_resize();
                redraw = true;
            }
            if let Some((app, ox, oy)) = self.drag {
                let pos = (self.mouse.0.saturating_sub(ox), self.mouse.1.saturating_sub(oy).min(self.h - DOCK - TITLE));
                // Dragging a maximized window restores it under the pointer.
                if self.win[app].maximized {
                    if self.mouse.1 <= oy + 8 { return redraw }
                    self.win[app].maximized = false;
                    let w = self.rect(app).2;
                    let ox = (ox * w / self.w).min(w - 120);
                    self.drag = Some((app, ox, oy));
                    self.win[app].pos = Some((self.mouse.0.saturating_sub(ox), pos.1));
                    if app == TERM { self.fit_terminal() }
                } else {
                    self.win[app].pos = Some(pos);
                }
                redraw = true;
            }
            let body = content(self.rect(FILES));
            redraw |= self.files.motion(self.shell.fs, body, self.mouse);
        }
        if let Some(mut menu) = self.menu {
            let hover = self.menu_row(&menu);
            if hover != menu.hover {
                menu.hover = hover;
                self.menu = Some(menu);
                redraw = true;
            }
        }
        if pressed & 1 != 0 { self.click(); redraw = true }
        if pressed & 2 != 0 { self.right_click(); redraw = true }
        redraw
    }

    fn click(&mut self) {
        let m = self.mouse;
        if let Some(menu) = self.menu.take() {
            if let Some(k) = self.menu_row(&menu) { self.run(menu.items[k]) }
            return;
        }
        if hit(m, dock_panel(self.w, self.h)) {
            if let Some(a) = (0..APPS).find(|&a| hit(m, dock_slot(self.w, self.h, a))) {
                if self.front() == Some(a) { self.minimize(a) } else { self.raise(a) }
            }
            return;
        }
        if let Some((app, edges)) = self.edge_at(m) {
            self.raise(app);
            self.resize = Some((app, edges, self.rect(app), m));
            return;
        }
        let Some(app) = self.window_at(m) else { return };
        self.raise(app);
        let r = self.rect(app);
        if m.1 < r.1 + TITLE {
            if hit(m, title_button(r, 0)) { return self.minimize(app) }
            if hit(m, title_button(r, 1)) { return self.maximize(app) }
            if hit(m, title_button(r, 2)) { return self.close(app) }
            // Double click on the title bar toggles maximize.
            if self.title_click.0 == app && self.now.wrapping_sub(self.title_click.1) < 450 {
                self.title_click.0 = APPS;
                return self.maximize(app);
            }
            self.title_click = (app, self.now);
            self.drag = Some((app, m.0 - r.0, m.1 - r.1));
            return;
        }
        let body = content(r);
        if app == TASKS {
            for a in 0..APPS {
                if self.win[a].open && hit(m, tasks::end_button(body, a)) { return self.close(a) }
                if hit(m, tasks::row(body, a)) { self.task_sel = a }
            }
        } else if app == FILES {
            let cwd = self.shell.cwd;
            self.files.press(self.shell.fs, cwd, body, m, self.now, self.shift, self.ctrl);
        }
    }

    fn right_click(&mut self) {
        let m = self.mouse;
        self.menu = None;
        if self.buttons & 1 != 0 { return }
        if let Some(a) = (0..APPS).find(|&a| hit(m, dock_slot(self.w, self.h, a))) {
            if self.win[a].open { self.open_menu(&[Item::Launch(a), Item::Minimize(a), Item::Close(a)]) }
            else { self.open_menu(&[Item::Launch(a)]) }
            return;
        }
        let Some(app) = self.window_at(m) else {
            if !hit(m, dock_panel(self.w, self.h)) { self.open_menu(&[Item::Launch(TERM), Item::Launch(FILES), Item::Launch(TASKS)]) }
            return;
        };
        self.raise(app);
        let r = self.rect(app);
        if m.1 < r.1 + TITLE {
            self.open_menu(&[Item::Minimize(app), Item::Maximize(app), Item::Close(app)]);
        } else if app == FILES {
            let mut items = [Item::Launch(0); 6];
            let acts = self.files.context(self.shell.fs, content(r), m);
            for (k, &a) in acts.iter().enumerate() { items[k] = Item::File(a) }
            self.open_menu(&items[..acts.len()]);
        }
    }

    pub fn render(&mut self, c: &mut Canvas) {
        self.files.validate(self.shell.fs);
        c.wallpaper();
        let front = self.front();
        let moving = self.anim.map(|a| a.0);
        for app in self.order {
            if self.visible(app) && moving != Some(app) {
                let r = self.rect(app);
                self.draw_window(c, app, front == Some(app), r, self.win[app].maximized);
            }
        }
        if let Some((app, fx, start)) = self.anim {
            let t = (self.now.wrapping_sub(start) * 256 / duration(fx)).min(256);
            // Ease in and out.
            let t = t * t * (768 - 2 * t) / 65536;
            let r = self.rect(app);
            let (x, y, w, h) = r;
            let from: Rect = match fx {
                Fx::Switch => (x + w / 40, y + h / 40, w - w / 20, h - h / 20),
                Fx::Resize(old) => old,
                _ => dock_slot(self.w, self.h, app),
            };
            // `amount` runs from 0 (at `from`) to 256 (the full window).
            let amount = if fx == Fx::Close { 256 - t } else { t };
            let now = (lerp(from.0, x, amount), lerp(from.1, y, amount), lerp(from.2, w, amount), lerp(from.3, h, amount));
            // The window is drawn for real at every step, so its contents reflow.
            if app == TERM { self.fit_terminal_to((now.0, now.1, now.2.max(MIN[TERM].0), now.3.max(MIN[TERM].1))) }
            self.draw_window(c, app, front == Some(app), now, self.win[app].maximized && t == 256);
            if app == TERM { self.fit_terminal() }
        }
        self.draw_dock(c, front);
        if let Some(menu) = &self.menu { self.draw_menu(c, menu) }
        self.files.draw_ghost(self.shell.fs, c, self.mouse);
    }

    fn draw_dock(&self, c: &mut Canvas, front: Option<usize>) {
        let panel = dock_panel(self.w, self.h);
        c.shadow(panel, 22);
        c.glass(panel, 22, CONTAINER, 120);
        for a in 0..APPS {
            let r = dock_slot(self.w, self.h, a);
            let active = front == Some(a);
            c.veil(r, 16, if active { PRIMARY } else { HIGHEST }, if active { 240 } else { 110 });
            c.icon(r.0 + 12, r.1 + 10, 28, ICONS[a], if active { ON_PRIMARY } else { ACCENT });
            if self.win[a].open {
                let w = if active { 20 } else { 8 };
                c.round((r.0 + (r.2 - w) / 2, r.1 + r.3 - 9, w, 4), 2, if active { GOLD } else { ACCENT });
            }
        }
    }

    fn draw_menu(&self, c: &mut Canvas, m: &Menu) {
        let r = (m.x, m.y, MENU_W, m.n * ROW + 12);
        c.shadow(r, 14);
        c.glass(r, 14, HIGH, 170);
        for (k, &item) in m.items[..m.n].iter().enumerate() {
            let (icon, label): (usize, &[u8]) = match item {
                Item::File(Act::Open) => (icons::OPEN, b"Open"),
                Item::File(Act::Cut) => (icons::CUT, b"Cut"),
                Item::File(Act::Copy) => (icons::COPY, b"Copy"),
                Item::File(Act::Paste) => (icons::PASTE, b"Paste"),
                Item::File(Act::Rename) => (icons::RENAME, b"Rename"),
                Item::File(Act::Delete) => (icons::DELETE, b"Delete"),
                Item::File(Act::NewFolder) => (icons::NEWFOLDER, b"New folder"),
                Item::File(Act::NewFile) => (icons::NEWFILE, b"New text file"),
                Item::File(Act::Up) => (icons::UP, b"Go up"),
                Item::File(Act::SelectAll) => (icons::CHECK, b"Select all"),
                Item::Launch(a) => (ICONS[a], NAMES[a]),
                Item::Minimize(_) => (icons::MINIMIZE, b"Minimize"),
                Item::Maximize(a) => if self.win[a].maximized { (icons::RESTORE, b"Restore") } else { (icons::MAXIMIZE, b"Full screen") },
                Item::Close(_) => (icons::CLOSE, b"Close"),
            };
            let y = m.y + 6 + k * ROW;
            if m.hover == Some(k) { c.round((m.x + 6, y, MENU_W - 12, ROW), 8, PRIMARY) }
            c.icon(m.x + 16, y + 7, 20, icon, if m.hover == Some(k) { ON_PRIMARY } else { ACCENT });
            c.text(m.x + 46, y + 6, m.x + MENU_W - 8, label, ON_SURFACE);
        }
    }

    fn draw_window(&self, c: &mut Canvas, app: usize, active: bool, r: Rect, full: bool) {
        let (x, y, w, h) = r;
        let radius = if full { 0 } else { RADIUS };
        if radius > 0 {
            c.shadow(r, radius);
            // The focused window casts a deeper shadow.
            if active { c.shadow(r, radius) }
        }
        c.glass(r, radius, CONTAINER, 184);
        c.set_clip((x, y, w, TITLE.min(h)));
        c.veil(r, radius, if active { HIGHEST } else { HIGH }, if active { 150 } else { 90 });

        c.set_clip(r);
        c.icon(x + 14, y + 10, 20, ICONS[app], if active { ACCENT } else { OUTLINE });
        c.text(x + 44, y + 9, (x + w).saturating_sub(116), NAMES[app], if active { ON_SURFACE } else { OUTLINE });
        let max = if self.win[app].maximized { icons::RESTORE } else { icons::MAXIMIZE };
        if w >= 160 {
            icon_button(c, title_button(r, 0), icons::MINIMIZE, if active { HIGH } else { CONTAINER }, ON_VARIANT);
            icon_button(c, title_button(r, 1), max, if active { HIGH } else { CONTAINER }, ON_VARIANT);
            icon_button(c, title_button(r, 2), icons::CLOSE, if active { PRIMARY } else { PRIMARY_CONTAINER }, ON_PRIMARY);
        }

        // Lay out for at least the minimum size; smaller animation frames are clipped.
        let body = content((x, y, w.max(MIN[app].0.min(self.w)), h.max(MIN[app].1.min(self.h - DOCK))));
        c.set_clip((x, y + TITLE, w, h.saturating_sub(TITLE)));
        match app {
            TERM => {
                c.veil((x + 6, y + TITLE + 5, body.2 - 12, body.3 - 11), 10, SURFACE, 200);
                self.term.render(c, x + 12, y + TITLE + 10);
            }
            FILES => self.files.draw(self.shell.fs, c, body, self.mouse),
            _ => tasks::draw(self, c, body),
        }
        c.unclip();
    }
}

fn duration(fx: Fx) -> u32 {
    match fx { Fx::Open => 220, Fx::Close => 170, Fx::Switch => 140, Fx::Resize(_) => 180 }
}
