//! Settings app: a sidebar of categories and one page for each.
use crate::desktop::Desktop;
use crate::gfx::*;
use crate::icons;
use crate::theme::*;
use crate::ui::*;
use crate::{blt, overlay, power, smp};

const PAGES: [(&[u8], usize); 4] = [(b"Display", icons::DISPLAY), (b"Power", icons::CLOCK), (b"Processor", icons::CPU), (b"About", icons::INFO)];
const SIDE: usize = 150;

fn tab(r: Rect, k: usize) -> Rect { (r.0 + 8, r.1 + 10 + k * 42, SIDE - 16, 36) }
/// Button `k` of the row on a page.
fn choice(r: Rect, k: usize) -> Rect { (r.0 + SIDE + 16 + k * 112, r.1 + 52, 106, 34) }

fn choices(page: usize) -> &'static [(&'static [u8], usize)] {
    match page {
        0 => &[(b"GPU 2D", icons::GPU), (b"CPU", icons::CPU), (b"Video", icons::VIDEO)],
        1 => &[(b"Max", icons::CHECK), (b"Balanced", icons::CHECK), (b"Saver", icons::CHECK)],
        2 => &[(b"Multi", icons::APPS), (b"Single", icons::CPU)],
        _ => &[(b"Restart", icons::RESTORE)],
    }
}

fn selected(page: usize) -> usize {
    match page {
        0 => if blt::active() { 0 } else { 1 },
        1 => power::mode() as usize,
        2 => if smp::enabled() { 0 } else { 1 },
        _ => usize::MAX,
    }
}

pub fn draw(d: &Desktop, c: &mut Canvas, r: Rect) {
    c.veil((r.0 + 4, r.1 + 4, SIDE - 8, r.3.saturating_sub(8)), 12, SURFACE, 180);
    for (k, &(name, icon)) in PAGES.iter().enumerate() {
        let t = tab(r, k);
        if d.page == k { c.round(t, 8, PRIMARY_CONTAINER); c.round((t.0, t.1 + 8, 3, 20), 1, ACCENT) }
        c.icon(t.0 + 12, t.1 + 8, 20, icon, ACCENT);
        c.text(t.0 + 40, t.1 + 7, t.0 + t.2, name, ON_SURFACE);
    }
    let (x, end) = (r.0 + SIDE + 16, r.0 + r.2 - 10);
    let heading: &[u8] = match d.page { 0 => b"Screen copy", 1 => b"Power mode", 2 => b"Cores", _ => b"SallyOS 0.11" };
    c.text(x, r.1 + 18, end, heading, ON_SURFACE);
    for (k, &(label, icon)) in choices(d.page).iter().enumerate() {
        button(c, choice(r, k), icon, label, selected(d.page) == k);
    }
    let s = &d.stats;
    let value = |label: &[u8], v: u32, unit: &[u8]| if v == 0 { Text::new().s(label).s(b"n/a") } else { Text::new().s(label).n(v).s(unit) };
    let (running, found) = smp::cores();
    let lines: [Text; 4] = match d.page {
        0 => [
            Text::new().n(c.w as u32).s(b" x ").n(c.h as u32).s(b", ").s(d.display.as_bytes()),
            Text::new().s(b"VSync  ").s(d.vsync.as_bytes()),
            Text::new().s(if !blt::present() { b"GPU copy needs Ivy Bridge" } else if blt::failed() { b"GPU copy failed, using CPU" } else if blt::active() { b"GPU copy is on" } else { b"GPU copy is experimental" }),
            Text::new().s(overlay::status()),
        ],
        1 => [
            value(b"CPU  ", s.mhz, b" MHz"),
            value(b"Temperature  ", s.temp, b" C"),
            value(b"GPU  ", blt::mhz(), b" MHz"),
            Text::new().s(if power::supported() { b"" } else { b"CPU control not available here" }),
        ],
        2 => [
            Text::new().s(b"Running  ").n(running as u32).s(b" of ").n(found as u32),
            Text::new().s(b"In use  ").n(smp::used() as u32),
            Text::new().s(b"Cores share the screen copy."),
            Text::new(),
        ],
        _ => [
            Text::new().s(s.hw.cpu_name()),
            Text::new().s(b"Memory  ").n(s.hw.ram_mb).s(b" MB"),
            Text::new().s(b"GPU  ").s(s.hw.gpu_vendor()),
            Text::new().s(b"Uptime  ").n(s.uptime / 60).s(b" min"),
        ],
    };
    for (k, l) in lines.iter().enumerate() { c.text(x, r.1 + 100 + k * 26, end, l.get(), ON_VARIANT); }
}

pub fn click(page: &mut usize, r: Rect, m: (usize, usize)) {
    for k in 0..PAGES.len() { if hit(m, tab(r, k)) { *page = k; return } }
    let Some(k) = (0..choices(*page).len()).find(|&k| hit(m, choice(r, k))) else { return };
    match (*page, k) {
        (0, 0) => blt::request(),
        (0, 1) => blt::off(),
        (0, _) => overlay::request(),
        (1, _) => { if k as u8 == power::SAVER { blt::off() } power::set(k as u8) }
        (2, _) => smp::set_enabled(k == 0),
        _ => crate::reboot(),
    }
}
