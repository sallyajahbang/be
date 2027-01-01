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
.long 20, 1024, 768, 32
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
p4: .skip 4096
p3: .skip 4096
p2: .skip 16384
.skip 262144
stack_top:
"#);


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

struct Gfx { fb: usize, pitch: usize, w: i32, h: i32 }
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
    fn present(&self) {
        let w = self.w as usize;
        for y in 0..self.h as usize {
            unsafe { core::ptr::copy_nonoverlapping(self.buf()[y * w..].as_ptr(), (self.fb + y * self.pitch) as *mut u32, w) }
        }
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
fn tsc() -> u64 { let (a, d): (u32, u32); unsafe { asm!("rdtsc", out("eax") a, out("edx") d) } (d as u64) << 32 | a as u64 }

// VSync: baca scanline GPU Intel Ivy Bridge (pipe A)
fn intel_mmio() -> usize {
    let cfg = |r: u32| { outl(0xcf8, 0x8000_1000 | r); inl(0xcfc) };
    let id = cfg(0);
    if id & 0xffff != 0x8086 || !matches!(id >> 16, 0x152 | 0x156 | 0x15a | 0x162 | 0x166 | 0x16a) { return 0; }
    (cfg(0x10) & !0xf) as usize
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
    let (mut a, d): (u32, u32);
    asm!("rdmsr", in("ecx") 0x277u32, out("eax") a, out("edx") d);
    a = a & !0xff00 | 0x0100;
    asm!("wrmsr", in("ecx") 0x277u32, in("eax") a, in("edx") d);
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
        b"help" => { t.print(b"help ls cd pwd mkdir touch cat write rm clear about reboot\nTab lengkapi, panah atas ulangi, F1 Terminal, F2 Settings\n", FG); true }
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
        b"about" => { t.print(b"Kontol OS 0.2 - kernel Rust untuk Asus X200CA\n", GREEN); true }
        b"reboot" => { outb(0x64, 0xfe); outb(0xcf9, 6); true }
        _ => false,
    };
    if !ok { t.print(b"gagal: perintah atau nama tidak valid\n", RED); }
}


#[derive(Clone, Copy)]
struct Win { x: i32, y: i32, w: i32, h: i32, open: bool }
struct Ui { win: [Win; 2], top: usize, mx: i32, my: i32, drag: Option<(i32, i32)>, cat: usize,
    wall: usize, acc: usize, light: bool, speed: i32, vsync: bool, mmio: usize, ram: u64,
    line: [u8; 64], len: usize, last: [u8; 64], llen: usize }

impl Ui {
    fn open(&mut self, i: usize) { self.win[i].open = true; self.top = i; }
    fn click(&mut self, g: &Gfx) {
        let (mx, my) = (self.mx, self.my);
        if my >= g.h - 40 { if mx < 120 { self.open(0) } else if mx < 240 { self.open(1) } return; }
        for i in [self.top, 1 - self.top] {
            let w = self.win[i];
            let (x, y) = (mx - w.x, my - w.y);
            if !w.open || x < 0 || y < 0 || x >= w.w || y >= w.h { continue; }
            self.top = i;
            if y < 32 { if x > w.w - 32 { self.win[i].open = false; self.top = 1 - i; } else { self.drag = Some((x, y)); } }
            else if i == 1 {
                let y = y - 32;
                if x < 150 { if y < 160 { self.cat = (y / 40) as usize; } return; }
                let col = ((x - 170) / 90).max(0) as usize;
                match (self.cat, y) {
                    (0, 46..=82) => self.wall = col.min(3),
                    (0, 126..=162) => self.acc = col.min(3),
                    (0, 206..=242) => self.light = col > 0,
                    (1, 46..=82) => self.vsync = col == 0,
                    (2, 46..=82) => self.speed = col.min(2) as i32 + 1,
                    _ => {}
                }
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
        for (i, n) in ["Terminal", "Settings"].iter().enumerate() {
            let x = i as i32 * 120;
            if self.win[i].open { g.rect(x + 20, g.h - 5, 80, 3, ACC[self.acc]); }
            g.text(x + 30, g.h - 32, n.as_bytes(), 0xffffff);
        }
        g.text(g.w - 110, g.h - 32, b"Kontol OS", ACC[self.acc]);
        for i in [1 - self.top, self.top] {
            let w = self.win[i];
            if !w.open { continue; }
            g.rect(w.x - 1, w.y - 1, w.w + 2, w.h + 2, if i == self.top { ACC[self.acc] } else { 0x45475a });
            g.rect(w.x, w.y, w.w, 32, 0x313244);
            g.text(w.x + 12, w.y + 5, if i == 0 { b"Terminal" } else { b"Settings" }, 0xffffff);
            g.text(w.x + w.w - 22, w.y + 5, b"x", RED);
            if i == 0 { self.term(g, w, fs, t) } else { self.settings(g, w) }
        }
        // kursor
        for j in 0..16 { g.rect(self.mx, self.my + j, j * 2 / 3 + 2, 1, 0x000000); g.rect(self.mx + 1, self.my + j, j * 2 / 3, 1, 0xffffff); }
    }
    fn term(&self, g: &Gfx, w: Win, fs: &Fs, t: &Term) {
        g.rect(w.x, w.y + 32, w.w, w.h - 32, 0x11111b);
        // salinan layar + baris input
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
        for (i, c) in CATS.iter().enumerate() {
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
                g.text(x, y + 80, if self.mmio != 0 { b"Metode: vblank GPU Intel" } else { b"GPU tidak didukung: pembatas frame" }, fg);
                num(g, x, y + 110, b"Lebar: ", g.w as u64, fg);
                num(g, x, y + 140, b"Tinggi: ", g.h as u64, fg);
            }
            2 => self.options(g, x, y, b"Kecepatan pointer", &["Pelan", "Sedang", "Cepat"], self.speed as usize - 1, fg),
            _ => {
                g.text(x, y, b"Kontol OS 0.2", fg);
                num(g, x, y + 30, b"RAM (MB): ", self.ram, fg);
                g.text(x, y + 60, b"Kernel: Rust, x86_64", fg);
            }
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
    let mut g = Gfx { fb: 0, pitch: 0, w: 0, h: 0 };
    let mut ram = 0;
    let mut p = mbi + 8;
    loop {
        let (ty, size) = unsafe { (read_unaligned(p as *const u32), read_unaligned((p + 4) as *const u32) as usize) };
        if ty == 0 { break; }
        unsafe {
            if ty == 4 { ram = read_unaligned((p + 12) as *const u32) as u64 / 1024 + 1; }
            if ty == 8 && *((p + 28) as *const u8) == 32 {
                g.fb = read_unaligned((p + 8) as *const u64) as usize;
                g.pitch = read_unaligned((p + 16) as *const u32) as usize;
                g.w = read_unaligned((p + 20) as *const u32).min(1920) as i32;
                g.h = read_unaligned((p + 24) as *const u32).min(1080) as i32;
            }
        }
        p += (size + 7) & !7;
    }
    if g.fb == 0 { loop { unsafe { asm!("hlt") } } }
    unsafe { write_combine(g.fb, g.pitch * g.h as usize) }
    mouse_init();
    fs.create(b"home", true);
    t.print(b"Kontol OS - ketik 'help'\n", GREEN);
    let mmio = intel_mmio();
    let mut u = Ui { win: [Win { x: 40, y: 40, w: 638, h: 440, open: true }, Win { x: 340, y: 240, w: 560, h: 380, open: false }],
        top: 0, mx: g.w / 2, my: g.h / 2, drag: None, cat: 0, wall: 0, acc: 0, light: false, speed: 2, vsync: true,
        mmio, ram, line: [0; 64], len: 0, last: [0; 64], llen: 0 };
    let (mut shift, mut caps, mut down, mut dirty) = (false, false, false, true);
    let (mut pkt, mut n, mut frame) = ([0u8; 3], 0, 0u64);
    loop {
        for _ in 0..64 {
            let st = inb(0x64);
            if st & 1 == 0 { break; }
            let b = inb(0x60);
            if st & 0x20 != 0 {
                if n == 0 && b & 8 == 0 { continue; }
                pkt[n] = b; n += 1;
                if n < 3 { continue; }
                n = 0;
                let dx = pkt[1] as i32 - ((pkt[0] as i32) << 4 & 0x100);
                let dy = pkt[2] as i32 - ((pkt[0] as i32) << 3 & 0x100);
                u.mx = (u.mx + dx * u.speed / 2).clamp(0, g.w - 1);
                u.my = (u.my - dy * u.speed / 2).clamp(0, g.h - 1);
                let press = pkt[0] & 1 != 0;
                if press && !down { u.click(&g); }
                if !press { u.drag = None; }
                down = press;
                if let Some((ox, oy)) = u.drag { let w = &mut u.win[u.top]; w.x = u.mx - ox; w.y = (u.my - oy).clamp(0, g.h - 72); }
                dirty = true;
            } else {
                let c = decode(b, &mut shift, &mut caps);
                if c == 0 { continue; }
                dirty = true;
                if c == 0x13 { u.open(0) }
                else if c == 0x14 { u.open(1) }
                else if u.top == 1 && u.win[1].open {
                    match c { 0x11 => u.cat = (u.cat + 3) % 4, 0x12 => u.cat = (u.cat + 1) % 4, 27 => { u.win[1].open = false; u.top = 0 } _ => {} }
                } else if u.win[0].open {
                    match c {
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
                    }
                }
            }
        }
        if dirty {
            u.draw(&g, fs, t);
            if u.vsync {
                if u.mmio != 0 { if !vblank(u.mmio) { u.mmio = 0; } }
                else { while tsc() - frame < 25_000_000 { core::hint::spin_loop() } }
            }
            frame = tsc();
            g.present();
            dirty = false;
        }
        core::hint::spin_loop();
    }
}

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop { unsafe { asm!("hlt") } } }
