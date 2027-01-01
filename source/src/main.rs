#![no_std]
#![no_main]

use core::arch::{asm, global_asm};
use core::ptr::{addr_of_mut, read_unaligned};

mod fs;
mod gfx;
mod shell;
mod term;
mod ps2;
mod desktop;
mod video;
mod gpu;
mod files;
mod icons;
mod sys;
mod tasks;
mod theme;
mod ui;
mod smp;
mod overlay;
mod settings;
mod blt;
mod idle;
mod power;

// Multiboot2 header + entry point. GRUB enters in 32-bit mode (BIOS or EFI).
global_asm!(
    r#"
.section .multiboot, "a"
.align 8
mb_start:
    .long 0xe85250d6
    .long 0
    .long mb_end - mb_start
    .long -(0xe85250d6 + (mb_end - mb_start))
    .short 5, 0
    .long 20
    .long 1366, 768, 32
    .align 8
    .short 0, 0
    .long 8
mb_end:

.section .bss
.align 16
stack_bottom: .skip 262144
stack_top:

.section .text
.global _start
_start:
    cli
    cld
    mov esp, offset stack_top
    mov esi, eax
    mov eax, cr0
    and eax, 0xfffffffb
    or eax, 2
    mov cr0, eax
    mov eax, cr4
    or eax, 0x600
    mov cr4, eax
    sub esp, 8
    push ebx
    push esi
    call kmain
1:  hlt
    jmp 1b
"#
);

use ps2::{inb, outb};

pub fn reboot() -> ! {
    unsafe { outb(0x64, 0xfe) };
    halt()
}

#[derive(Clone, Copy)]
pub enum Key { Char(u8), Enter, Back, Del, Tab, Left, Right, Up, Down, Home, End, ClearScreen, Cancel, Cut, Paste, Esc, F(u8), Switch, CloseWindow, Minimize, Maximize, SelectAll }

// Scancode set 1, layout US.
const LOWER: &[u8; 58] = b"\0\x001234567890-=\0\0qwertyuiop[]\0\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
const UPPER: &[u8; 58] = b"\0\0!@#$%^&*()_+\0\0QWERTYUIOP{}\0\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";

#[derive(Default)]
struct Kbd { shift: u8, ctrl: bool, alt: bool, caps: bool, ext: bool }

impl Kbd {
    fn decode(&mut self, code: u8) -> Option<Key> {
        if code == 0xe0 {
            self.ext = true;
            return None;
        }
        let ext = core::mem::take(&mut self.ext);
        let down = code & 0x80 == 0;
        let code = code & 0x7f;
        match code {
            0x2a | 0x36 => {
                if !ext {
                    let bit = if code == 0x2a { 1 } else { 2 };
                    if down { self.shift |= bit } else { self.shift &= !bit }
                }
                return None;
            }
            0x1d => { self.ctrl = down; return None }
            0x38 => { self.alt = down; return None }
            _ => {}
        }
        if !down { return None }
        Some(match code {
            0x3a => { self.caps = !self.caps; return None }
            0x1c => Key::Enter,
            0x0e => Key::Back,
            0x0f if self.alt => Key::Switch,
            0x0f => Key::Tab,
            0x3e if self.alt => Key::CloseWindow,
            0x3b..=0x3e => Key::F(code - 0x3b),
            0x01 => Key::Esc,
            0x43 => Key::Minimize, // F9
            0x57 => Key::Maximize, // F11
            0x4b => Key::Left,
            0x4d => Key::Right,
            0x48 => Key::Up,
            0x50 => Key::Down,
            0x47 => Key::Home,
            0x4f => Key::End,
            0x53 => Key::Del,
            0x35 if ext => Key::Char(b'/'),
            _ => {
                let low = *LOWER.get(code as usize)?;
                if low == 0 { return None }
                if self.ctrl {
                    return match low { b'l' => Some(Key::ClearScreen), b'c' => Some(Key::Cancel), b'x' => Some(Key::Cut), b'v' => Some(Key::Paste), b'a' => Some(Key::SelectAll), _ => None };
                }
                let mut upper = self.shift != 0;
                if low.is_ascii_lowercase() { upper ^= self.caps }
                Key::Char(if upper { UPPER[code as usize] } else { low })
            }
        })
    }
}

static mut FS: fs::Fs = fs::Fs::new();

fn tsc() -> u64 {
    unsafe { core::arch::x86::_rdtsc() }
}

extern "C" { static _end: u8; }

/// Boot animation: the name zooms and fades in while a bar fills.
fn splash(c: &mut gfx::Canvas) {
    let start = ps2::millis();
    loop {
        let ms = ps2::millis().wrapping_sub(start);
        let t = (ms * 256 / 700).min(256);
        let ease = (256 - (256 - t) * (256 - t) / 256) as usize;
        c.rect(0, 0, c.w, c.h, theme::SURFACE);
        c.begin_layer((0, 0, 72, 22));
        c.rect(0, 0, 72, 22, theme::SURFACE);
        c.text(4, 0, 72, b"SallyOS", theme::ACCENT);
        let (w, h) = (144 + ease * 144 / 256, 44 + ease * 44 / 256);
        c.end_layer((0, 0, 72, 22), ((c.w - w) / 2, c.h / 2 - h, w, h), ease as u32, 0);
        c.rect(c.w / 2 - 100, c.h / 2 + 30, 200, 4, theme::HIGHEST);
        c.rect(c.w / 2 - 100, c.h / 2 + 30, (ms as usize / 8).min(200), 4, theme::ACCENT);
        c.present();
        if ms >= 1700 { return }
    }
}

#[no_mangle]
extern "C" fn kmain(magic: u32, info: *const u8) -> ! {
    if magic != 0x36d76289 {
        halt();
    }
    let mut canvas = None;
    let mut display = "";
    let mut vsync = "off (no GPU driver)";
    let mut flip = None;
    let mut ram_kb = 0;
    let mut safe_video = false;
    let mut rsdt = 0;
    let mut framebuffer = None;
    // Whether the RAM the display driver may borrow is free.
    let mut spare = false;
    ps2::calibrate();
    unsafe {
        let mut tag = info.add(8);
        loop {
            let kind = read_unaligned(tag as *const u32);
            let size = read_unaligned(tag.add(4) as *const u32) as usize;
            if kind == 0 {
                break;
            }
            // Kernel command line: "nogpu" keeps the firmware's video mode.
            if kind == 1 && size > 8 {
                let text = core::slice::from_raw_parts(tag.add(8), size - 8);
                safe_video = text.windows(5).any(|w| w == b"nogpu");
            }
            // Memory map: add up every usable region.
            if kind == 6 {
                let entry = read_unaligned(tag.add(8) as *const u32) as usize;
                let mut at = 16;
                while at + entry <= size {
                    if read_unaligned(tag.add(at + 16) as *const u32) == 1 {
                        let base = read_unaligned(tag.add(at) as *const u64);
                        let len = read_unaligned(tag.add(at + 8) as *const u64);
                        ram_kb += (len >> 10) as u32;
                        spare |= base <= gpu::SPARE_AT as u64 && base + len >= (gpu::SPARE_AT + gpu::SPARE) as u64;
                    }
                    at += entry;
                }
            }
            // ACPI root pointer (old or new form): the RSDT address is at byte 16.
            if (kind == 14 || kind == 15) && rsdt == 0 { rsdt = read_unaligned(tag.add(24) as *const u32) }
            if kind == 8 {
                framebuffer = Some(tag);
            }
            tag = tag.add((size + 7) & !7);
        }
        // GRUB's information block must not be in the borrowed RAM.
        let (from, to) = (info as u32, info as u32 + read_unaligned(info as *const u32));
        spare &= to <= gpu::SPARE_AT || from >= gpu::SPARE_AT + gpu::SPARE;
        // Set the display up only now that the whole memory map is known.
        if let Some(tag) = framebuffer {
            let addr = read_unaligned(tag.add(8) as *const u64);
            let bpp = *tag.add(28) as usize;
            if (bpp == 32 || bpp == 24) && addr < 0xffff_0000 {
                let pitch = read_unaligned(tag.add(16) as *const u32);
                let height = read_unaligned(tag.add(24) as *const u32);
                let width = read_unaligned(tag.add(20) as *const u32);
                let mut mode = gpu::Mode { fb: addr as u32, pitch, w: width, h: height, status: "firmware (safe video)", vsync: "off (no GPU driver)", flip: None };
                if !safe_video && bpp == 32 { mode = gpu::native(mode, spare) }
                display = mode.status;
                vsync = mode.vsync;
                // Cover the second buffer too when there is one.
                let reach = mode.flip.as_ref().map_or(0, |f| f.surf[1] - f.surf[0]);
                video::write_combine(mode.fb, reach + mode.pitch * mode.h);
                flip = mode.flip;
                canvas = Some(gfx::Canvas::new(mode.fb as usize as *mut u8, mode.pitch as usize, mode.w as usize, mode.h as usize, bpp));
            }
        }
    }
    let Some(mut c) = canvas else { halt() };
    if let Some(f) = flip { c.use_flip(f) }

    let shell = shell::Shell::new(unsafe { &mut *addr_of_mut!(FS) });
    let mut d = desktop::Desktop::new(shell, c.w, c.h);
    d.stats.hw = sys::Info::detect();
    d.stats.hw.ram_mb = (ram_kb + 512) / 1024;
    d.stats.hw.kernel_kb = (core::ptr::addr_of!(_end) as u32 - 0x100000) / 1024;
    d.display = display;
    d.vsync = vsync;
    // The safe video entry also skips the sleep timer and power control.
    if !safe_video {
        unsafe { idle::init(); smp::start(rsdt) };
        power::set(power::MAX);
    }
    splash(&mut c);
    ps2::init_mouse();
    d.now = ps2::millis();

    let mut kbd = Kbd::default();
    let mut mouse = ps2::Mouse::default();
    let mut moved = true;
    let (mut dirty, mut busy, mut start, mut polls) = (true, 0u64, tsc(), 0u32);
    d.stats.time = ps2::time();
    d.stats.date = ps2::date();
    // Frames drawn and cycles spent on them in the current second.
    let (mut frames, mut spent) = (0u32, 0u64);
    // TSC cycles per microsecond, measured over one millisecond.
    let per_us = {
        let a = tsc();
        ps2::delay_ms(5);
        (((tsc() - a) as u32) / 5000).max(1)
    };
    loop {
        let t0 = tsc();
        d.now = ps2::millis();
        for _ in 0..64 {
            let status = unsafe { inb(0x64) };
            if status & 1 == 0 { break }
            let byte = unsafe { inb(0x60) };
            if status & 0x20 != 0 {
                if let Some((dx, dy, buttons)) = mouse.feed(byte, tsc()) {
                    (d.shift, d.ctrl) = (kbd.shift != 0, kbd.ctrl);
                    dirty |= d.pointer(dx, dy, buttons);
                    moved = true;
                }
            } else if let Some(key) = kbd.decode(byte) {
                (d.shift, d.ctrl) = (kbd.shift != 0, kbd.ctrl);
                d.key(key);
                dirty = true;
            }
        }
        if d.now.wrapping_sub(polls) >= 200 {
            polls = d.now;
            let now = ps2::time();
            if now != d.stats.time {
                let total = tsc() - start;
                // 64-bit division is unavailable without extra runtime code, so scale down first.
                d.stats.load = ((busy >> 16) as u32 * 100) / ((total >> 16) as u32).max(1);
                d.stats.uptime += 1;
                d.stats.time = now;
                d.stats.fps = frames;
                // Scaled down to 32 bits: 64-bit division needs extra runtime code.
                d.stats.frame_us = if frames == 0 { 0 } else { ((spent >> 6) as u32 / frames) / (per_us >> 6).max(1) };
                d.stats.record();
                (d.stats.mhz, d.stats.temp) = power::sensors();
                d.stats.date = ps2::date();
                (frames, spent) = (0, 0);
                busy = 0;
                start = tsc();
                dirty = true;
            }
        }
        dirty |= overlay::tick(d.now);
        if mouse.idle(tsc()) && d.animating() { dirty = true }
        // With vsync, wait (without blocking input) for the last frame to be shown.
        if (dirty || moved) && mouse.idle(tsc()) && c.ready() {
            let from = tsc();
            if dirty { d.render(&mut c) }
            c.set_pointer(d.mouse, d.cursor_kind());
            c.present();
            if dirty {
                frames += 1;
                spent += tsc() - from;
            }
            dirty = false;
            moved = false;
            busy += tsc() - t0;
        }
        // Halt unless a frame is waiting to be drawn.
        if !(dirty || moved) || !c.ready() { idle::wait() }
    }
}

fn halt() -> ! {
    loop {
        unsafe { asm!("hlt") };
    }
}

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! {
    halt()
}
