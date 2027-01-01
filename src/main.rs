#![no_std]
#![no_main]
use core::arch::{asm, global_asm};
use core::ptr::{addr_of_mut, read_unaligned, read_volatile};
// Header Multiboot2 + masuk long mode (identity map 4 GiB)
global_asm!(r#"
.section .multiboot, "a"
.balign 8
mb: .long 0xe85250d6, 0, mbe-mb, -(0xe85250d6 + (mbe-mb))
.short 5, 0
.long 20, 1366, 768, 32
.balign 8
.short 0, 0
.long 8
mbe:
.section .text
.code32
.global _start
_start:
  cli
  cld
  mov esp, offset stack_top
  mov esi, ebx
  mov edi, offset p3
  or edi, 3
  mov dword ptr [p4], edi
  mov edi, offset p2
  or edi, 3
  mov ecx, 0
1:mov dword ptr [p3 + ecx*8], edi
  add edi, 4096
  inc ecx
  cmp ecx, 4
  jne 1b
  mov ecx, 0
2:mov eax, ecx
  shl eax, 21
  or eax, 0x83
  mov dword ptr [p2 + ecx*8], eax
  inc ecx
  cmp ecx, 2048
  jne 2b
  mov eax, cr4
  or eax, 0x620
  mov cr4, eax
  mov eax, offset p4
  mov cr3, eax
  mov ecx, 0xC0000080
  rdmsr
  or eax, 0x100
  wrmsr
  mov eax, cr0
  and eax, 0xfffffffb
  or eax, 0x80000002
  mov cr0, eax
  lgdt [gdtr]
  ljmp 8, offset long_mode
.code64
long_mode:
  mov ax, 16
  mov ds, ax
  mov es, ax
  mov ss, ax
  mov edi, esi
  call kmain
.balign 8
gdt: .quad 0, 0x00af9a000000ffff, 0x00cf92000000ffff
gdtr: .short 23
.long gdt
.section .bss
.balign 4096
.global p4
p4: .skip 4096
p3: .skip 4096
p2: .skip 16384
.skip 262144
stack_top:
"#);


mod hda;
mod smp;
static UI: &[u8] = include_bytes!("ui.bin");
static MONO: &[u8] = include_bytes!("mono.bin");
const GREEN: u32 = 0xa6e3a1;
const RED: u32 = 0xf38ba8;
const BLUE: u32 = 0x89b4fa;
const YELLOW: u32 = 0xf9e2af;
const FG: u32 = 0xcdd6f4;
const COLS: usize = 70;
const ROWS: usize = 20;
const CMDS: [&str; 12] = ["help","ls","cd","pwd","mkdir","touch","cat","write","rm","clear","about","reboot"];
const WALL: [u32; 4] = [0x1e3a5f, 0x3b2a55, 0x14463c, 0x4a2a2a];
const ACC: [u32; 4] = [0x89b4fa, 0xcba6f7, 0xa6e3a1, 0xfab387];
const CATS: [&str; 4] = ["Tampilan", "Layar", "Mouse", "Sistem"];

static mut BACK: [u32; 1920 * 1080] = [0; 1920 * 1080];

struct Gfx { fb: usize, pitch: usize, w: i32, h: i32, bytes: usize }
impl Gfx {
    fn buf(&self) -> &'static mut [u32; 1920 * 1080] { unsafe { &mut *addr_of_mut!(BACK) } }
    fn rect(&self, x: i32, y: i32, w: i32, h: i32, c: u32) {
        let (x0, x1) = (x.max(0), (x + w).min(self.w));
        if x0 >= x1 { return; }
        for j in y.max(0)..(y + h).min(self.h) {
            let r = (j * self.w) as usize;
            self.buf()[r + x0 as usize..r + x1 as usize].fill(c);
        }
    }
    fn glyph(&self, f: &[u8], gw: i32, gh: i32, x: i32, y: i32, ch: u8, col: u32) -> i32 {
        let o = (ch.clamp(32, 126) - 32) as usize * (1 + (gw * gh) as usize);
        for j in 0..gh { for i in 0..gw {
            let a = f[o + 1 + (j * gw + i) as usize] as u32;
            let (px, py) = (x + i, y + j);
            if a == 0 || px < 0 || py < 0 || px >= self.w || py >= self.h { continue; }
            let p = &mut self.buf()[(py * self.w + px) as usize];
            let mix = |s: u32| (((col >> s & 255) * a + (*p >> s & 255) * (255 - a)) / 255) << s;
            *p = mix(16) | mix(8) | mix(0);
        }}
        f[o] as i32
    }
    fn text(&self, mut x: i32, y: i32, s: &[u8], c: u32) -> i32 {
        for &ch in s { x += self.glyph(UI, 18, 22, x, y, ch, c); }
        x
    }
    fn present(&self) { smp::copy(self.buf().as_ptr() as usize, self.fb, self.pitch, self.w as usize, self.h as usize, self.bytes) }
    // kursor digambar langsung ke layar; area lama dipulihkan dari back buffer
    fn cursor(&self, old: (i32, i32), new: (i32, i32)) {
        let put = |x: i32, y: i32, c: u32| if x >= 0 && y >= 0 && x < self.w && y < self.h {
            for k in 0..self.bytes { unsafe { core::ptr::write_volatile((self.fb + y as usize * self.pitch + x as usize * self.bytes + k) as *mut u8, (c >> (k * 8)) as u8) } }
        };
        for j in 0..16 { for i in 0..13 {
            let (x, y) = (old.0 + i, old.1 + j);
            if x < self.w && y < self.h { put(x, y, self.buf()[(y * self.w + x) as usize]); }
        }}
        for j in 0..16 { for i in 0..j * 2 / 3 + 2 {
            put(new.0 + i, new.1 + j, if i == 0 || i > j * 2 / 3 || j == 15 { 0 } else { 0xffffff });
        }}
    }
}

struct Term { x: usize, y: usize, cells: [[(u8, u32); COLS]; ROWS] }
static mut TERM: Term = Term { x: 0, y: 0, cells: [[(b' ', 0); COLS]; ROWS] };
impl Term {
    fn newline(&mut self) {
        self.x = 0;
        if self.y + 1 < ROWS { self.y += 1; return; }
        self.cells.copy_within(1.., 0);
        self.cells[ROWS - 1] = [(b' ', 0); COLS];
    }
    fn put(&mut self, c: u8, col: u32) {
        if c == b'\n' { return self.newline(); }
        if self.x >= COLS { self.newline(); }
        self.cells[self.y][self.x] = (c, col);
        self.x += 1;
    }
    fn print(&mut self, s: &[u8], col: u32) { for &c in s { self.put(c, col) } }
    fn clear(&mut self) { self.cells = [[(b' ', 0); COLS]; ROWS]; self.x = 0; self.y = 0; }
}
// RAM filesystem: node 0 = root
#[derive(Clone, Copy)]
struct Node { used: bool, dir: bool, parent: usize, name: [u8; 24], nlen: usize, data: [u8; 512], len: usize }
const EMPTY: Node = Node { used: false, dir: false, parent: 0, name: [0; 24], nlen: 0, data: [0; 512], len: 0 };
struct Fs { n: [Node; 64], cwd: usize }
static mut FS: Fs = Fs { n: [EMPTY; 64], cwd: 0 };

impl Fs {
    fn name(&self, i: usize) -> &[u8] { &self.n[i].name[..self.n[i].nlen] }
    fn find(&self, name: &[u8]) -> Option<usize> {
        (1..64).find(|&i| self.n[i].used && self.n[i].parent == self.cwd && self.name(i) == name)
    }
    fn create(&mut self, name: &[u8], dir: bool) -> Option<usize> {
        if name.is_empty() || name.len() > 24 || name.contains(&b'/') || name == b".." || self.find(name).is_some() { return None; }
        let i = (1..64).find(|&i| !self.n[i].used)?;
        self.n[i] = EMPTY;
        let n = &mut self.n[i];
        n.used = true; n.dir = dir; n.parent = self.cwd; n.nlen = name.len();
        n.name[..name.len()].copy_from_slice(name);
        Some(i)
    }
}


fn inb(port: u16) -> u8 { let v; unsafe { asm!("in al, dx", out("al") v, in("dx") port) } v }
fn outb(port: u16, v: u8) { unsafe { asm!("out dx, al", in("dx") port, in("al") v) } }
fn outl(port: u16, v: u32) { unsafe { asm!("out dx, eax", in("dx") port, in("eax") v) } }
fn inl(port: u16) -> u32 { let v; unsafe { asm!("in eax, dx", out("eax") v, in("dx") port) } v }
use smp::tsc;

// VSync: baca scanline GPU Intel Ivy Bridge (pipe A)
fn pci(dev: u32, f: u32, r: u32) -> u32 { outl(0xcf8, 0x8000_0000 | dev << 11 | f << 8 | r); inl(0xcfc) }
fn intel_mmio() -> usize {
    let id = pci(2, 0, 0);
    if id & 0xffff != 0x8086 || !matches!(id >> 16, 0x102 | 0x106 | 0x10a | 0x112 | 0x116 | 0x122 | 0x126 | 0x152 | 0x156 | 0x15a | 0x162 | 0x166 | 0x16a) { return 0; }
    (pci(2, 0, 0x10) & !0xf) as usize
}
fn find_audio() -> Option<hda::Hda> {
    // 00:1b.0 = audio analog PCH; dicek dulu supaya tidak memilih audio HDMI
    for d in core::iter::once(27).chain(0..32) { for f in 0..8 {
        if pci(d, f, 0) & 0xffff == 0xffff || pci(d, f, 8) >> 16 != 0x0403 { continue; }
        outl(0xcf8, 0x8000_0004 | d << 11 | f << 8);
        let c = inl(0xcfc);
        outl(0xcfc, c & 0xffff | 6);
        let bar = (pci(d, f, 0x10) & !0xf) as usize;
        if bar != 0 && pci(d, f, 0x14) == 0 { return hda::Hda::init(bar); }
    }}
    None
}
// Resolusi asli panel: matikan panel fitter (penarik gambar) di iGPU Intel
struct Native { m: usize, pipe: usize, old: [u32; 5], new: [u32; 5], on: bool }
impl Native {
    fn regs(&self) -> [usize; 5] {
        let (p, f) = (self.pipe * 0x1000, self.pipe * 0x800);
        [0x70188 + p, 0x6001c + p, 0x68080 + f, 0x68070 + f, 0x68074 + f]
    }
    fn find(m: usize) -> Option<Native> {
        if m == 0 { return None; }
        let rd = |o: usize| unsafe { read_volatile((m + o) as *const u32) };
        for pipe in 0..2 {
            let p = pipe * 0x1000;
            let cntr = rd(0x70180 + p);
            // pipe dan plane aktif, memori linear (bukan tiled)
            if rd(0x70008 + p) >> 31 == 0 || cntr >> 31 == 0 || cntr & 1 << 10 != 0 { continue; }
            let (w, h) = ((rd(0x60000 + p) & 0x1fff) + 1, (rd(0x6000c + p) & 0x1fff) + 1);
            if w > 1920 || h > 1080 || (rd(0x6001c + p) >> 16) + 1 >= w { continue; }
            let mut n = Native { m, pipe, old: [0; 5], new: [(w * 4 + 63) & !63, (w - 1) << 16 | (h - 1), 0, 0, 0], on: false };
            n.old = n.regs().map(rd);
            return Some(n);
        }
        None
    }
    fn set(&mut self, on: bool, g: &mut Gfx) {
        let v = if on { self.new } else { self.old };
        for (r, x) in self.regs().into_iter().zip(v) { unsafe { core::ptr::write_volatile((self.m + r) as *mut u32, x) } }
        // tulis ulang alamat surface supaya perubahan diterapkan
        let surf = (self.m + 0x7019c + self.pipe * 0x1000) as *mut u32;
        unsafe { core::ptr::write_volatile(surf, read_volatile(surf)) }
        g.pitch = v[0] as usize;
        g.w = (v[1] >> 16) as i32 + 1;
        g.h = (v[1] & 0xffff) as i32 + 1;
        self.on = on;
    }
}
// Kecerahan panel (Ivy Bridge: PWM CPU, maksimum di PCH)
fn backlight(m: usize, pct: u32) {
    if m == 0 { return; }
    let max = unsafe { read_volatile((m + 0xc8254) as *const u32) } >> 16;
    if max > 0 { unsafe { core::ptr::write_volatile((m + 0x48254) as *mut u32, max * pct / 100) } }
}
// Frekuensi TSC (kHz) diukur dengan PIT channel 2
fn tsc_khz() -> u64 {
    outb(0x61, inb(0x61) & !2 | 1);
    outb(0x43, 0xb0); outb(0x42, 0x9c); outb(0x42, 0x2e); // 10 ms
    let t = tsc();
    while inb(0x61) & 0x20 == 0 && tsc() - t < 1_000_000_000 {}
    ((tsc() - t) / 10).max(1000)
}
pub fn set_pat() {
    unsafe {
        let (mut a, d): (u32, u32);
        asm!("rdmsr", in("ecx") 0x277u32, out("eax") a, out("edx") d);
        a = a & !0xff00 | 0x0100;
        asm!("wrmsr", in("ecx") 0x277u32, in("eax") a, in("edx") d);
    }
}
fn vblank(m: usize) -> bool {
    let rd = |o: usize| unsafe { read_volatile((m + o) as *const u32) };
    let active = (rd(0x6000c) & 0x1fff) + 1;
    let t = tsc();
    for want in [false, true] {
        while (rd(0x70000) & 0x1fff >= active) != want {
            if tsc() - t > 100_000_000 { return false; }
        }
    }
    true
}
// Framebuffer write-combining supaya salin frame cepat
unsafe fn write_combine(fb: usize, len: usize) {
    set_pat();
    let cr3: usize;
    asm!("mov {}, cr3", out(reg) cr3);
    let p3 = *(cr3 as *const u64) as usize & !0xfff;
    let mut p = fb & !0x1fffff;
    while p < fb + len && p < 1 << 32 {
        let p2 = *((p3 + (p >> 30) * 8) as *const u64) as usize & !0xfff;
        *((p2 + ((p >> 21) & 511) * 8) as *mut u64) |= 8;
        p += 1 << 21;
    }
    asm!("wbinvd", "mov cr3, {}", in(reg) cr3);
}

fn wait_in() { for _ in 0..100000 { if inb(0x64) & 2 == 0 { break; } } }
fn wait_out() { for _ in 0..100000 { if inb(0x64) & 1 != 0 { break; } } }
fn mouse_cmd(v: u8) { wait_in(); outb(0x64, 0xd4); wait_in(); outb(0x60, v); wait_out(); inb(0x60); }
fn mouse_init() {
    wait_in(); outb(0x64, 0xa8);
    wait_in(); outb(0x64, 0x20); wait_out();
    let c = inb(0x60) & !0x20;
    wait_in(); outb(0x64, 0x60); wait_in(); outb(0x60, c);
    mouse_cmd(0xf6); mouse_cmd(0xf4);
    for _ in 0..100000 { if inb(0x64) & 1 != 0 { inb(0x60); } }
}

fn decode(s: u8, shift: &mut bool, caps: &mut bool) -> u8 {
    const LO: &[u8] = b"\0\x1b1234567890-=\x08\tqwertyuiop[]\n\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
    const HI: &[u8] = b"\0\x1b!@#$%^&*()_+\x08\tQWERTYUIOP{}\n\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";
    match s {
        0x2a | 0x36 => *shift = true,
        0xaa | 0xb6 => *shift = false,
        0x3a => *caps = !*caps,
        0x48 => return 0x11,
        0x50 => return 0x12,
        0x3b => return 0x13, // F1
        0x3c => return 0x14, // F2
        0x3d => return 0x15, // F3
        0x3f => return 0x16, // F5
        _ if (s as usize) < LO.len() => {
            let mut c = if *shift { HI[s as usize] } else { LO[s as usize] };
            if *caps && c.is_ascii_alphabetic() { c ^= 0x20; }
            return c;
        }
        _ => {}
    }
    0
}
fn path(t: &mut Term, fs: &Fs, i: usize) {
    if i == 0 { return; }
    path(t, fs, fs.n[i].parent);
    t.put(b'/', BLUE);
    t.print(fs.name(i), BLUE);
}

fn split(s: &[u8]) -> (&[u8], &[u8]) {
    match s.iter().position(|&c| c == b' ') { Some(i) => (&s[..i], &s[i + 1..]), None => (s, &[]) }
}

fn complete(fs: &Fs, line: &mut [u8; 64], len: &mut usize) {
    let start = line[..*len].iter().rposition(|&c| c == b' ').map_or(0, |i| i + 1);
    let word = &line[start..*len];
    let found: Option<&[u8]> = if start == 0 {
        CMDS.iter().map(|c| c.as_bytes()).find(|c| c.starts_with(word))
    } else {
        (1..64).filter(|&i| fs.n[i].used && fs.n[i].parent == fs.cwd).map(|i| fs.name(i)).find(|n| n.starts_with(word))
    };
    if let Some(f) = found {
        if start + f.len() <= 60 { line[start..start + f.len()].copy_from_slice(f); *len = start + f.len(); }
    }
}

fn run(t: &mut Term, fs: &mut Fs, line: &[u8]) {
    let (cmd, arg) = split(line);
    let ok = match cmd {
        b"" => true,
        b"help" => { t.print(b"help ls cd pwd mkdir touch cat write rm clear about reboot\nTab lengkapi, panah atas ulangi, F1 Terminal, F2 Settings, F3 Task Manager\n", FG); true }
        b"ls" => {
            for i in 1..64 { if fs.n[i].used && fs.n[i].parent == fs.cwd {
                let d = fs.n[i].dir;
                t.print(fs.name(i), if d { BLUE } else { FG });
                t.print(if d { b"/  " } else { b"  " }, BLUE);
            }}
            t.newline(); true
        }
        b"pwd" => { if fs.cwd == 0 { t.put(b'/', BLUE) } path(t, fs, fs.cwd); t.newline(); true }
        b"cd" => {
            if arg.is_empty() || arg == b"/" { fs.cwd = 0; true }
            else if arg == b".." { fs.cwd = fs.n[fs.cwd].parent; true }
            else { match fs.find(arg) { Some(i) if fs.n[i].dir => { fs.cwd = i; true } _ => false } }
        }
        b"mkdir" => fs.create(arg, true).is_some(),
        b"touch" => fs.create(arg, false).is_some(),
        b"cat" => match fs.find(arg) {
            Some(i) if !fs.n[i].dir => { t.print(&fs.n[i].data[..fs.n[i].len], FG); t.newline(); true }
            _ => false,
        },
        b"write" => {
            let (f, text) = split(arg);
            match fs.find(f).or_else(|| fs.create(f, false)) {
                Some(i) if !fs.n[i].dir => { fs.n[i].data[..text.len()].copy_from_slice(text); fs.n[i].len = text.len(); true }
                _ => false,
            }
        }
        b"rm" => match fs.find(arg) {
            Some(i) if !(1..64).any(|c| fs.n[c].used && fs.n[c].parent == i) => { fs.n[i].used = false; true }
            _ => false,
        },
        b"clear" => { t.clear(); true }
        b"about" => { t.print(b"Kontol OS 0.3 - kernel Rust untuk Asus X200CA\n", GREEN); true }
        b"reboot" => { outb(0x64, 0xfe); outb(0xcf9, 6); true }
        _ => false,
    };
    if !ok { t.print(b"gagal: perintah atau nama tidak valid\n", RED); }
}


#[derive(Clone, Copy)]
struct Win { x: i32, y: i32, w: i32, h: i32, open: bool }
const APPS: [&str; 3] = ["Terminal", "Settings", "Task Manager"];
struct Ui { win: [Win; 3], z: [usize; 3], mx: i32, my: i32, drag: Option<(i32, i32)>, cat: usize,
    wall: usize, acc: usize, light: bool, speed: i32, vsync: bool, mmio: usize, ram: u64, kmem: u64,
    audio: Option<hda::Hda>, vol: usize, bright: usize, stop_at: u64, khz: u64,
    up: u64, fps: u64, frames: u64, us: u64, load: [u64; smp::MAX],
    line: [u8; 64], len: usize, last: [u8; 64], llen: usize }

impl Ui {
    fn top(&self) -> Option<usize> { self.z.iter().rev().copied().find(|&i| self.win[i].open) }
    fn open(&mut self, i: usize) {
        self.win[i].open = true;
        let p = self.z.iter().position(|&a| a == i).unwrap_or(0);
        self.z[p..].rotate_left(1);
    }
    fn beep(&mut self) {
        if let Some(a) = &self.audio { a.play([2000, 6000, 14000][self.vol]); self.stop_at = tsc() + self.khz * 500; }
    }
    fn click(&mut self, g: &Gfx) {
        let (mx, my) = (self.mx, self.my);
        if my >= g.h - 40 { if mx < 450 { self.open((mx / 150) as usize) } return; }
        for k in (0..3).rev() {
            let i = self.z[k];
            let w = self.win[i];
            let (x, y) = (mx - w.x, my - w.y);
            if !w.open || x < 0 || y < 0 || x >= w.w || y >= w.h { continue; }
            self.open(i);
            if y < 32 { if x > w.w - 32 { self.win[i].open = false; } else { self.drag = Some((x, y)); } return; }
            let y = y - 32;
            if i == 1 {
                if x < 150 { if y < 200 { self.cat = (y / 40) as usize; } return; }
                let col = ((x - 170) / 90).max(0) as usize;
                match (self.cat, y) {
                    (0, 46..=82) => self.wall = col.min(3),
                    (0, 126..=162) => self.acc = col.min(3),
                    (0, 206..=242) => self.light = col > 0,
                    (1, 46..=82) => self.vsync = col == 0,
                    (1, 126..=162) => { self.bright = col.min(3); backlight(self.mmio, self.bright as u32 * 25 + 25) }
                    (2, 46..=82) => self.speed = col.min(2) as i32 + 1,
                    (3, 46..=82) => { self.vol = col.min(2); self.beep() }
                    _ => {}
                }
            }
            // tombol "Akhiri" di Task Manager
            if i == 2 && x > w.w - 110 {
                let a = (y - 330) / 28;
                if y >= 330 && a < 3 { self.win[a as usize].open = false; }
            }
            return;
        }
    }
    fn options(&self, g: &Gfx, x: i32, y: i32, title: &[u8], opts: &[&str], sel: usize, fg: u32) {
        g.text(x, y, title, fg);
        for (i, o) in opts.iter().enumerate() {
            let bx = x + i as i32 * 90;
            let on = i == sel;
            g.rect(bx, y + 30, 82, 34, if on { ACC[self.acc] } else { 0x585b70 });
            g.text(bx + 8, y + 36, o.as_bytes(), if on { 0x11111b } else { 0xffffff });
        }
    }
    fn draw(&self, g: &Gfx, fs: &Fs, t: &Term) {
        g.rect(0, 0, g.w, g.h, WALL[self.wall]);
        g.rect(0, g.h - 40, g.w, 40, 0x11111b);
        for (i, n) in APPS.iter().enumerate() {
            let x = i as i32 * 150;
            if self.win[i].open { g.rect(x + 20, g.h - 5, 100, 3, ACC[self.acc]); }
            g.text(x + 24, g.h - 32, n.as_bytes(), 0xffffff);
        }
        g.text(g.w - 110, g.h - 32, b"Kontol OS", ACC[self.acc]);
        for i in self.z {
            let w = self.win[i];
            if !w.open { continue; }
            g.rect(w.x - 1, w.y - 1, w.w + 2, w.h + 2, if Some(i) == self.top() { ACC[self.acc] } else { 0x45475a });
            g.rect(w.x, w.y, w.w, 32, 0x313244);
            g.text(w.x + 12, w.y + 5, APPS[i].as_bytes(), 0xffffff);
            g.text(w.x + w.w - 22, w.y + 5, b"x", RED);
            match i { 0 => self.term(g, w, fs, t), 1 => self.settings(g, w), _ => self.tasks(g, w) }
        }
    }
    fn term(&self, g: &Gfx, w: Win, fs: &Fs, t: &Term) {
        g.rect(w.x, w.y + 32, w.w, w.h - 32, 0x11111b);
        let mut v = Term { x: t.x, y: t.y, cells: t.cells };
        prompt(&mut v, fs);
        let line = &self.line[..self.len];
        let (cmd, _) = split(line);
        let ok = CMDS.iter().any(|c| c.as_bytes() == cmd);
        for (i, &c) in line.iter().enumerate() { v.put(c, if i < cmd.len() { if ok { GREEN } else { RED } } else { YELLOW }); }
        v.put(b'_', FG);
        for (y, row) in v.cells.iter().enumerate() { for (x, &(c, col)) in row.iter().enumerate() {
            if c != b' ' { g.glyph(MONO, 9, 20, w.x + 4 + x as i32 * 9, w.y + 36 + y as i32 * 20, c, col); }
        }}
    }
    fn settings(&self, g: &Gfx, w: Win) {
        let (bg, side, fg) = if self.light { (0xeff1f5, 0xdce0e8, 0x1e1e2e) } else { (0x1e1e2e, 0x181825, FG) };
        let (x, y) = (w.x + 170, w.y + 48);
        g.rect(w.x, w.y + 32, w.w, w.h - 32, bg);
        g.rect(w.x, w.y + 32, 150, w.h - 32, side);
        for (i, c) in ["Tampilan", "Layar", "Mouse", "Suara", "Sistem"].iter().enumerate() {
            let cy = w.y + 32 + i as i32 * 40;
            if i == self.cat { g.rect(w.x, cy, 150, 40, ACC[self.acc]); }
            g.text(w.x + 16, cy + 9, c.as_bytes(), if i == self.cat { 0x11111b } else { fg });
        }
        match self.cat {
            0 => {
                self.options(g, x, y, b"Warna wallpaper", &["Biru", "Ungu", "Hijau", "Merah"], self.wall, fg);
                self.options(g, x, y + 80, b"Warna aksen", &["Biru", "Ungu", "Hijau", "Oranye"], self.acc, fg);
                self.options(g, x, y + 160, b"Tema Settings", &["Gelap", "Terang"], self.light as usize, fg);
            }
            1 => {
                self.options(g, x, y, b"VSync", &["Nyala", "Mati"], !self.vsync as usize, fg);
                if self.mmio != 0 { self.options(g, x, y + 80, b"Kecerahan", &["25%", "50%", "75%", "100%"], self.bright, fg); }
                else { g.text(x, y + 80, b"GPU tidak didukung", fg); }
                num(g, x, y + 160, b"Lebar: ", g.w as u64, fg);
                num(g, x, y + 190, b"Tinggi: ", g.h as u64, fg);
            }
            2 => self.options(g, x, y, b"Kecepatan pointer", &["Pelan", "Sedang", "Cepat"], self.speed as usize - 1, fg),
            3 if self.audio.is_some() => self.options(g, x, y, b"Volume (klik = tes suara)", &["Pelan", "Sedang", "Keras"], self.vol, fg),
            3 => { g.text(x, y, b"Audio HDA tidak ditemukan", fg); }
            _ => {
                g.text(x, y, b"Kontol OS 0.3", fg);
                num(g, x, y + 30, b"RAM (MB): ", self.ram, fg);
                g.text(x, y + 60, b"Kernel: Rust, x86_64", fg);
            }
        }
    }
    fn tasks(&self, g: &Gfx, w: Win) {
        g.rect(w.x, w.y + 32, w.w, w.h - 32, 0x1e1e2e);
        let (x, y) = (w.x + 14, w.y + 40);
        let mut name = [0u8; 48];
        for (i, l) in (0x8000_0002u32..=0x8000_0004).enumerate() {
            let r = unsafe { core::arch::x86_64::__cpuid(l) };
            for (j, v) in [r.eax, r.ebx, r.ecx, r.edx].iter().enumerate() {
                name[i * 16 + j * 4..i * 16 + j * 4 + 4].copy_from_slice(&v.to_le_bytes());
            }
        }
        for b in name.iter_mut() { if *b == 0 { *b = b' ' } }
        g.text(x, y, &name, ACC[self.acc]);
        for i in 0..smp::ONLINE.load(core::sync::atomic::Ordering::SeqCst) {
            let cy = y + 28 + i as i32 * 24;
            num(g, x, cy, b"CPU ", i as u64, FG);
            g.rect(x + 70, cy + 5, 300, 12, 0x45475a);
            g.rect(x + 70, cy + 5, self.load[i] as i32 * 3, 12, GREEN);
            num(g, x + 384, cy, b"% ", self.load[i], FG);
        }
        num(g, x, y + 126, b"RAM total (MB): ", self.ram, FG);
        num(g, x + 250, y + 126, b"Kernel (MB): ", self.kmem, FG);
        num(g, x, y + 152, b"Frame/detik: ", self.fps, FG);
        num(g, x + 250, y + 152, b"Frame (us): ", self.us, FG);
        num(g, x, y + 178, b"Uptime (detik): ", self.up, FG);
        g.text(x, y + 204, if self.mmio != 0 { b"iGPU: Intel Ivy Bridge" } else { b"iGPU: framebuffer saja" }, FG);
        g.text(x + 250, y + 204, if self.audio.is_some() { b"Audio: HDA aktif" } else { b"Audio: tidak ada" }, FG);
        g.text(x, y + 240, b"Aplikasi", ACC[self.acc]);
        for (i, a) in APPS.iter().enumerate() {
            let ay = w.y + 362 + i as i32 * 28;
            g.text(x, ay, a.as_bytes(), FG);
            g.text(x + 180, ay, if self.win[i].open { b"berjalan" } else { b"tertutup" }, FG);
            if self.win[i].open { g.rect(w.x + w.w - 100, ay - 1, 80, 24, 0x585b70); g.text(w.x + w.w - 88, ay, b"Akhiri", 0xffffff); }
        }
    }
}
fn num(g: &Gfx, x: i32, y: i32, label: &[u8], mut n: u64, c: u32) {
    let mut d = [0u8; 20];
    let mut i = 20;
    loop { i -= 1; d[i] = b'0' + (n % 10) as u8; n /= 10; if n == 0 { break; } }
    let x = g.text(x, y, label, c);
    g.text(x, y, &d[i..], c);
}
fn prompt(t: &mut Term, fs: &Fs) {
    if fs.cwd == 0 { t.put(b'/', BLUE) }
    path(t, fs, fs.cwd);
    t.print(b" > ", GREEN);
}

#[no_mangle]
extern "C" fn kmain(mbi: usize) -> ! {
    let (t, fs) = unsafe { (&mut *addr_of_mut!(TERM), &mut *addr_of_mut!(FS)) };
    let mut g = Gfx { fb: 0, pitch: 0, w: 0, h: 0, bytes: 4 };
    let (mut ram, mut rsdp) = (0u64, 0);
    let mut p = mbi + 8;
    loop {
        let (ty, size) = unsafe { (read_unaligned(p as *const u32), read_unaligned((p + 4) as *const u32) as usize) };
        if ty == 0 { break; }
        unsafe {
            if ty == 14 && rsdp == 0 || ty == 15 { rsdp = p + 8; }
            // peta memori lengkap: jumlahkan semua region RAM (tipe 1)
            if ty == 6 {
                let es = read_unaligned((p + 8) as *const u32) as usize;
                let mut e = p + 16;
                while es > 0 && e + es <= p + size {
                    if read_unaligned((e + 16) as *const u32) == 1 { ram += read_unaligned((e + 8) as *const u64); }
                    e += es;
                }
            }
            if ty == 8 && matches!(*((p + 28) as *const u8), 24 | 32) {
                g.bytes = *((p + 28) as *const u8) as usize / 8;
                g.fb = read_unaligned((p + 8) as *const u64) as usize;
                g.pitch = read_unaligned((p + 16) as *const u32) as usize;
                g.w = read_unaligned((p + 20) as *const u32).min(1920) as i32;
                g.h = read_unaligned((p + 24) as *const u32).min(1080) as i32;
            }
        }
        p += (size + 7) & !7;
    }
    if g.fb == 0 { loop { unsafe { asm!("hlt") } } }
    let khz = tsc_khz();
    let mut native = if g.bytes == 4 { Native::find(intel_mmio()) } else { None };
    if let Some(n) = &mut native { n.set(true, &mut g); }
    unsafe { write_combine(g.fb, 1920 * 1088 * 4); smp::start(rsdp, khz) }
    mouse_init();
    fs.create(b"home", true);
    t.print(b"Kontol OS - ketik 'help'\n", GREEN);
    extern "C" { static kernel_end: u8; }
    let kmem = (unsafe { core::ptr::addr_of!(kernel_end) } as u64 - 0x100000) >> 20;
    let w = |x, y, w, h, open| Win { x, y, w, h, open };
    let mut u = Ui { win: [w(20, 20, 638, 440, true), w(340, 200, 560, 380, false), w(250, 60, 520, 480, false)], z: [2, 1, 0],
        mx: g.w / 2, my: g.h / 2, drag: None, cat: 0, wall: 0, acc: 0, light: false, speed: 2, vsync: true,
        mmio: intel_mmio(), ram: (ram + (1 << 20) - 1) >> 20, kmem, audio: find_audio(), vol: 1, bright: 3, stop_at: 0, khz,
        up: 0, fps: 0, frames: 0, us: 0, load: [0; smp::MAX], line: [0; 64], len: 0, last: [0; 64], llen: 0 };
    let (mut shift, mut caps, mut down, mut dirty) = (false, false, false, true);
    let (mut pkt, mut n, mut second) = ([0u8; 3], 0, tsc());
    let (mut shown, mut bsp) = ((0, 0), 0u64);
    let (mut last_byte, mut rx, mut ry) = (0u64, 0i32, 0i32);
    loop {
        for _ in 0..64 {
            let st = inb(0x64);
            if st & 1 == 0 { break; }
            let b = inb(0x60);
            let t0 = tsc();
            if st & 0x20 != 0 {
                // jeda antar byte terlalu lama = paket terpotong, mulai ulang
                if t0 - last_byte > khz * 50 { n = 0; }
                last_byte = t0;
                // byte pertama: bit 3 wajib 1, bit overflow wajib 0
                if n == 0 && b & 0xc8 != 0x08 { continue; }
                pkt[n] = b; n += 1;
                if n < 3 { continue; }
                n = 0;
                let dx = pkt[1] as i32 - ((pkt[0] as i32) << 4 & 0x100);
                let dy = pkt[2] as i32 - ((pkt[0] as i32) << 3 & 0x100);
                // sisa pembagian disimpan supaya gerakan halus
                rx += dx * u.speed; ry += dy * u.speed;
                u.mx = (u.mx + rx / 2).clamp(0, g.w - 1);
                u.my = (u.my - ry / 2).clamp(0, g.h - 1);
                rx %= 2; ry %= 2;
                let press = pkt[0] & 1 != 0;
                if press && !down { u.click(&g); dirty = true; }
                if !press { u.drag = None; }
                down = press;
                if let (Some((ox, oy)), Some(i)) = (u.drag, u.top()) {
                    let (x, y) = (u.mx - ox, (u.my - oy).clamp(0, g.h - 72));
                    if (x, y) != (u.win[i].x, u.win[i].y) { u.win[i].x = x; u.win[i].y = y; dirty = true; }
                }
            } else {
                let c = decode(b, &mut shift, &mut caps);
                if c == 0 { continue; }
                dirty = true;
                if c == 0x16 {
                    // F5: balik ke mode lama kalau gambar rusak
                    if let Some(n) = &mut native { let on = !n.on; n.set(on, &mut g); u.mx = 0; u.my = 0; }
                }
                else if (0x13..=0x15).contains(&c) { u.open((c - 0x13) as usize) }
                else if let Some(top) = u.top() {
                    if c == 27 { u.win[top].open = false }
                    else if top == 1 { match c { 0x11 => u.cat = (u.cat + 4) % 5, 0x12 => u.cat = (u.cat + 1) % 5, _ => {} } }
                    else if top == 0 { match c {
                        b'\n' => {
                            let (line, len) = (u.line, u.len);
                            prompt(t, fs); t.print(&line[..len], FG); t.newline();
                            run(t, fs, &line[..len]);
                            u.last = line; u.llen = len; u.len = 0;
                        }
                        8 => u.len = u.len.saturating_sub(1),
                        b'\t' => complete(fs, &mut u.line, &mut u.len),
                        0x11 => { u.line = u.last; u.len = u.llen; }
                        32..=126 if u.len < 60 => { u.line[u.len] = c; u.len += 1; }
                        _ => {}
                    }}
                }
            }
            bsp += tsc() - t0;
        }
        if u.stop_at != 0 && tsc() > u.stop_at { if let Some(a) = &u.audio { a.stop() } u.stop_at = 0; }
        if tsc() - second > khz * 1000 {
            use core::sync::atomic::Ordering::SeqCst;
            for i in 0..smp::MAX {
                let busy = smp::CORES[i].busy.swap(0, SeqCst) + if i == 0 { core::mem::take(&mut bsp) } else { 0 };
                u.load[i] = (busy * 100 / (tsc() - second)).min(100);
            }
            u.fps = core::mem::take(&mut u.frames);
            u.up += 1; second = tsc();
            if u.win[2].open { dirty = true; }
        }
        if dirty {
            let t0 = tsc();
            u.draw(&g, fs, t);
            bsp += tsc() - t0;
            if u.vsync && u.mmio != 0 { vblank(u.mmio); }
            g.present();
            u.us = (tsc() - t0) * 1000 / khz;
            u.frames += 1;
            shown = (u.mx, u.my);
            g.cursor(shown, shown);
            dirty = false;
        } else if shown != (u.mx, u.my) {
            g.cursor(shown, (u.mx, u.my));
            shown = (u.mx, u.my);
        }
        core::hint::spin_loop();
    }
}

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop { unsafe { asm!("hlt") } } }
