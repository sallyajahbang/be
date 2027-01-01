//! Task Manager: CPU, memory, graphics, storage and running applications.
use crate::desktop::{APPS, Desktop};
use crate::fs::{DATA, NODES};
use crate::gfx::*;
use crate::icons;
use crate::sys::Info;
use crate::theme::*;
use crate::ui::*;

pub const HISTORY: usize = 48;

pub struct Stats {
    pub hw: Info,
    pub load: u32,
    pub uptime: u32,
    pub mhz: u32,
    pub temp: u32,
    pub date: (u8, u8, u8),
    pub time: (u8, u8, u8),
    /// Average time to draw a frame in the last second, in microseconds.
    pub frame_us: u32,
    pub fps: u32,
    pub load_log: [u8; HISTORY],
    pub frame_log: [u8; HISTORY],
}

impl Stats {
    pub const fn new() -> Stats {
        Stats { hw: Info::EMPTY, load: 0, uptime: 0, mhz: 0, temp: 0, date: (1, 1, 0), time: (0, 0, 0), frame_us: 0, fps: 0, load_log: [0; HISTORY], frame_log: [0; HISTORY] }
    }

    /// Called once per second.
    pub fn record(&mut self) {
        self.load_log.copy_within(1.., 0);
        self.load_log[HISTORY - 1] = self.load.min(100) as u8;
        self.frame_log.copy_within(1.., 0);
        // Full scale is 50 ms.
        self.frame_log[HISTORY - 1] = (self.frame_us / 500).min(100) as u8;
    }
}

fn graph(c: &mut Canvas, r: Rect, log: &[u8; HISTORY]) {
    c.veil(r, 8, SURFACE, 190);
    let step = (r.2 - 8) / HISTORY;
    let x0 = r.0 + r.2 - 4 - step * HISTORY;
    for (k, &v) in log.iter().enumerate() {
        let h = (v as usize * (r.3 - 8) / 100).max(2);
        c.rect(x0 + k * step, r.1 + r.3 - 4 - h, step.saturating_sub(1).max(1), h, if v > 0 { ACCENT } else { OUTLINE_VAR });
    }
}

fn meter(c: &mut Canvas, r: Rect, used: u32, total: u32) {
    c.round(r, r.3 / 2, HIGHEST);
    let w = (used.min(total) as usize * r.2 / total.max(1) as usize).max(r.3);
    c.round((r.0, r.1, w, r.3), r.3 / 2, PRIMARY);
}

fn title(c: &mut Canvas, r: Rect, icon: usize, name: &[u8], value: &[u8]) {
    c.icon(r.0 + 12, r.1 + 10, 20, icon, ACCENT);
    let end = r.0 + r.2 - 12;
    c.text(r.0 + 40, r.1 + 9, end, name, ON_SURFACE);
    c.text(end.saturating_sub(text_width(value)), r.1 + 9, end, value, ACCENT);
}

/// CPU, memory, GPU, system and the application list, arranged for the window width.
fn cards(r: Rect) -> [Rect; 5] {
    let (x, y, w, h) = r;
    let cols = if w >= 900 { 4 } else if w >= 560 { 2 } else { 1 };
    let rows = 4 / cols;
    let list = 32 + APPS * 34 + 6;
    let cw = w.saturating_sub(12 + 12 * cols) / cols;
    let ch = (h.saturating_sub(list + 16 + 8 * rows) / rows).min(240);
    let card = |k: usize| (x + 12 + (k % cols) * (cw + 12), y + 8 + (k / cols) * (ch + 8), cw, ch);
    [card(0), card(1), card(2), card(3), (x + 12, y + 8 + rows * (ch + 8), w.saturating_sub(24), list)]
}

/// The End Task button of application `a`.
pub fn end_button(r: Rect, a: usize) -> Rect {
    let list = cards(r)[4];
    (list.0 + list.2 - 124, list.1 + 36 + a * 34, 112, 30)
}

pub fn row(r: Rect, a: usize) -> Rect {
    let list = cards(r)[4];
    (list.0 + 6, list.1 + 34 + a * 34, list.2 - 12, 34)
}

pub fn draw(d: &Desktop, c: &mut Canvas, r: Rect) {
    let s = &d.stats;
    let [cpu, ram, gpu, sys, apps] = cards(r);
    for k in [cpu, ram, gpu, sys, apps] { c.veil(k, 14, HIGH, 170) }
    // Whether something `height` tall starting `at` pixels down still fits in a card.
    let fits = |k: Rect, at: usize, height: usize| at + height + 6 <= k.3;

    title(c, cpu, icons::CPU, b"CPU", Text::new().n(s.load).s(b" %").get());
    let end = cpu.0 + cpu.2 - 12;
    let lines = [
        Text::new().s(s.hw.cpu_name()),
        Text::new().n(s.hw.threads).s(b" thread(s), ").n(crate::smp::used() as u32).s(b" used"),
    ];
    for (k, l) in lines.iter().enumerate() {
        if fits(cpu, 32 + k * 20, LH) { c.text(cpu.0 + 12, cpu.1 + 32 + k * 20, end, l.get(), ON_VARIANT); }
    }
    if fits(cpu, 78, 24) { graph(c, (cpu.0 + 12, cpu.1 + 78, cpu.2 - 24, cpu.3 - 88), &s.load_log) }

    let total_kb = s.hw.ram_mb * 1024;
    // The first megabyte (firmware area) plus everything the kernel reserves.
    let used_kb = s.hw.kernel_kb + 1024;
    title(c, ram, icons::RAM, b"Memory", Text::new().n(used_kb / 1024).s(b" / ").n(s.hw.ram_mb).s(b" MB").get());
    let end = ram.0 + ram.2 - 12;
    if fits(ram, 36, 10) { meter(c, (ram.0 + 12, ram.1 + 36, ram.2 - 24, 10), used_kb, total_kb) }
    let lines = [
        Text::new().s(b"Reserved by SallyOS  ").n(used_kb / 1024).s(b" MB"),
        Text::new().s(b"Free  ").n(total_kb.saturating_sub(used_kb) / 1024).s(b" MB"),
        Text::new().s(b"Usable in total  ").n(s.hw.ram_mb).s(b" MB"),
    ];
    for (k, l) in lines.iter().enumerate() {
        if fits(ram, 54 + k * 22, LH) { c.text(ram.0 + 12, ram.1 + 54 + k * 22, end, l.get(), ON_VARIANT); }
    }

    title(c, gpu, icons::GPU, b"GPU", s.hw.gpu_vendor());
    let end = gpu.0 + gpu.2 - 12;
    let lines = [
        Text::new().s(b"PCI ID  ").hex4(s.hw.gpu.0).s(b":").hex4(s.hw.gpu.1),
        Text::new().s(b"Screen  ").n(c.w as u32).s(b" x ").n(c.h as u32).s(b", ").n((c.w * c.h * 4 / 1024) as u32).s(b" KB"),
        Text::new().s(b"Mode  ").s(d.display.as_bytes()),
        Text::new().s(b"VSync  ").s(d.vsync.as_bytes()),
        Text::new().s(b"Frame  ").n(s.frame_us / 1000).s(b".").n(s.frame_us / 100 % 10).s(b" ms, ").n(s.fps).s(b" fps"),
    ];
    for (k, l) in lines.iter().enumerate() {
        if fits(gpu, 32 + k * 19, LH) { c.text(gpu.0 + 12, gpu.1 + 32 + k * 19, end, l.get(), ON_VARIANT); }
    }
    if fits(gpu, 132, 24) { graph(c, (gpu.0 + 12, gpu.1 + 132, gpu.2 - 24, gpu.3 - 142), &s.frame_log) }

    title(c, sys, icons::INFO, b"System", b"SallyOS 0.10");
    let fs = &*d.shell.fs;
    let nodes = fs.n.iter().filter(|n| n.used).count() as u32;
    let bytes: u32 = fs.n.iter().filter(|n| n.used && !n.dir).map(|n| n.len as u32).sum();
    let end = sys.0 + sys.2 - 12;
    let (h, m, sec) = s.time;
    let up = s.uptime;
    let rows = [
        (icons::CLOCK, Text::new().s(b"Time  ").two(h).s(b":").two(m).s(b":").two(sec)),
        (icons::CHECK, Text::new().s(b"Uptime  ").n(up / 60).s(b" min ").n(up % 60).s(b" s")),
        (icons::DRIVE, Text::new().s(b"RAM disk  ").n(bytes).s(b" B of ").n((NODES * DATA / 1024) as u32).s(b" KB")),
        (icons::FILE, Text::new().s(b"Files and folders  ").n(nodes).s(b" / ").n(NODES as u32)),
    ];
    for (k, (icon, l)) in rows.iter().enumerate() {
        if !fits(sys, 33 + k * 25, LH) { break }
        c.icon(sys.0 + 12, sys.1 + 34 + k * 25, 20, *icon, OUTLINE);
        c.text(sys.0 + 40, sys.1 + 33 + k * 25, end, l.get(), ON_VARIANT);
    }
    if fits(sys, 140, 10) { meter(c, (sys.0 + 12, sys.1 + 140, sys.2 - 24, 10), nodes, NODES as u32) }

    title(c, apps, icons::APPS, b"Applications", b"");
    for a in 0..APPS {
        let line = row(r, a);
        if d.task_sel == a { c.round(line, 10, PRIMARY_CONTAINER) }
        let end = line.0 + line.2;
        c.icon(line.0 + 8, line.1 + 7, 20, Desktop::app_icon(a), ACCENT);
        c.text(line.0 + 38, line.1 + 6, end, Desktop::app_name(a), ON_SURFACE);
        c.text(line.0 + (line.2 / 2).min(240), line.1 + 6, end, d.status(a), ON_VARIANT);
        if d.win[a].open { button(c, end_button(r, a), icons::CLOSE, b"End Task", true) }
    }
}
