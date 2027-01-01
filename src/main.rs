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
.global gdtr
gdtr: .short 23
.quad gdt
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
mod idt;
mod input;
mod shell;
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
const WALL: [u32; 4] = [0x1e3a5f, 0x3b2a55, 0x14463c, 0x4a2a2a];
const ACC: [u32; 4] = [0x89b4fa, 0xcba6f7, 0xa6e3a1, 0xfab387];
const CATS: [&str; 5] = ["Appearance", "Display", "Mouse", "Sound", "System"];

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
    /// salin (file) atau pindah node ke folder `dir` dengan nama `name`
    fn transfer(&mut self, src: usize, dir: usize, name: &[u8], keep: bool) -> bool {
        let mut a = dir;
        while a != 0 { if a == src { return false; } a = self.n[a].parent; }
        let old = self.cwd;
        self.cwd = dir;
        let ok = if name.is_empty() || name.len() > 24 || name == b".." || name.contains(&b'/') || self.find(name).is_some() { false }
            else if keep {
                if self.n[src].dir { false } else if let Some(i) = self.create(name, false) {
                    self.n[i].data = self.n[src].data; self.n[i].len = self.n[src].len; true
                } else { false }
            } else {
                let n = &mut self.n[src];
                n.parent = dir; n.nlen = name.len(); n.name[..name.len()].copy_from_slice(name); true
            };
        self.cwd = old;
        ok
    }
    fn remove(&mut self, i: usize) -> bool {
        if (1..64).any(|c| self.n[c].used && self.n[c].parent == i) { return false; }
        self.n[i].used = false;
        true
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
            input::poll();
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

fn decode(s: u8, shift: &mut bool, caps: &mut bool) -> u8 {
    const LO: &[u8] = b"\0\x1b1234567890-=\x08\tqwertyuiop[]\n\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
    const HI: &[u8] = b"\0\x1b!@#$%^&*()_+\x08\tQWERTYUIOP{}\n\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";
    match s {
        0x2a | 0x36 => *shift = true,
        0xaa | 0xb6 => *shift = false,
        0x3a => *caps = !*caps,
        0x48 => return 0x11,
        0x50 => return 0x12,
        0x4d => return 0x19, // panah kanan
        0x3b => return 0x13, // F1
        0x3c => return 0x14, // F2
        0x3d => return 0x15, // F3
        0x3f => return 0x16, // F5
        0x3e => return 0x17, // F4
        0x40 => return 0x18, // F6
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

#[derive(Clone, Copy)]
struct Win { x: i32, y: i32, w: i32, h: i32, open: bool }
const APPS: [&str; 4] = ["Terminal", "Settings", "Task Manager", "Files"];
struct Ui { anim: Option<(usize, u64, bool)>, tab_at: u64, sel: usize, clip: Option<(usize, bool)>, win: [Win; 4], z: [usize; 4], mx: i32, my: i32, drag: Option<(i32, i32)>, cat: usize,
    wall: usize, acc: usize, light: bool, speed: i32, vsync: bool, mmio: usize, ram: u64, kmem: u64,
    audio: Option<hda::Hda>, vol: usize, bright: usize, stop_at: u64, khz: u64,
    up: u64, fps: u64, frames: u64, us: u64, load: [u64; smp::MAX],
    sh: shell::Sh, armed: usize, pkt: [u8; 6], bad: u64, focal: bool }

impl Ui {
    fn top(&self) -> Option<usize> { self.z.iter().rev().copied().find(|&i| self.win[i].open) }
    fn open(&mut self, i: usize) {
        if !self.win[i].open { self.anim = Some((i, tsc(), true)); }
        self.win[i].open = true;
        let p = self.z.iter().position(|&a| a == i).unwrap_or(0);
        self.z[p..].rotate_left(1);
    }
    fn close(&mut self, i: usize) {
        if self.win[i].open { self.anim = Some((i, tsc(), false)); }
        self.win[i].open = false;
    }
    fn set_cat(&mut self, c: usize) { self.armed = 9; self.cat = c; self.tab_at = tsc(); }
    /// progres animasi 0..=256
    fn progress(&self, since: u64) -> i32 { ((tsc().saturating_sub(since)) * 256 / (self.khz * 160)).min(256) as i32 }
    fn files_click(&mut self, fs: &mut Fs, x: i32, y: i32) {
        if self.sel != 0 && (!fs.n[self.sel].used || fs.n[self.sel].parent != fs.cwd) { self.sel = 0; }
        if (4..32).contains(&y) {
            let sel = self.sel;
            match (x - 6) / 72 {
                0 => { fs.cwd = fs.n[fs.cwd].parent; self.sel = 0; }
                k @ (1 | 2) => {
                    for n in 1..10u8 {
                        let mut name = *b"folder0";
                        if k == 2 { name = *b"file_00"; name[5] = b'_'; }
                        name[6] = b'0' + n;
                        if fs.create(&name, k == 1).is_some() { break; }
                    }
                }
                3 if sel != 0 => { if fs.remove(sel) { self.sel = 0; } }
                4 if sel != 0 => self.clip = Some((sel, true)),
                5 if sel != 0 => self.clip = Some((sel, false)),
                6 => if let Some((src, keep)) = self.clip {
                    if fs.n[src].used {
                        let mut name = [0u8; 24];
                        let l = fs.n[src].nlen;
                        name[..l].copy_from_slice(&fs.n[src].name[..l]);
                        if fs.transfer(src, fs.cwd, &name[..l], keep) && !keep { self.clip = None; }
                    }
                }
                _ => {}
            }
        } else if y >= 40 {
            let row = ((y - 40) / 24) as usize;
            if let Some(i) = (1..64).filter(|&i| fs.n[i].used && fs.n[i].parent == fs.cwd).nth(row).filter(|_| row < 12) {
                // klik kedua pada folder terpilih = buka
                if self.sel == i && fs.n[i].dir { fs.cwd = i; self.sel = 0; } else { self.sel = i; }
            }
        }
    }
    fn click(&mut self, g: &Gfx, fs: &mut Fs) {
        let (mx, my) = (self.mx, self.my);
        if my >= g.h - 40 { if mx < 600 { self.open((mx / 150) as usize) } return; }
        for k in (0..4).rev() {
            let i = self.z[k];
            let w = self.win[i];
            let (x, y) = (mx - w.x, my - w.y);
            if !w.open || x < 0 || y < 0 || x >= w.w || y >= w.h { continue; }
            self.open(i);
            if y < 32 { if x > w.w - 32 { self.close(i); } else { self.drag = Some((x, y)); } return; }
            let y = y - 32;
            if i == 1 {
                if x < 150 { if y < 200 { self.set_cat((y / 40) as usize); } return; }
                // hanya kena kalau benar-benar di dalam tombol
                if x < 170 || (x - 170) % 90 >= 82 { return; }
                let col = ((x - 170) / 90) as usize;
                match (self.cat, y) {
                    (0, 46..=79) if col < 4 => self.wall = col,
                    (0, 126..=159) if col < 4 => self.acc = col,
                    (0, 206..=239) if col < 2 => self.light = col == 1,
                    (1, 46..=79) if col < 2 => self.vsync = col == 0,
                    (1, 126..=159) if col < 4 && self.mmio != 0 => { self.bright = col; backlight(self.mmio, col as u32 * 25 + 25) }
                    (2, 46..=79) if col < 3 => self.speed = col as i32 + 1,
                    (3, 46..=79) if col < 3 => { self.vol = col; self.beep() }
                    // klik dua kali supaya tidak crash tanpa sengaja
                    (4, 146..=179) if col < 4 => { if self.armed == col { shell::crash(col) } self.armed = col; }
                    _ => {}
                }
            }
            if i == 2 && x > w.w - 100 && x < w.w - 20 && y >= 330 {
                let a = ((y - 330) / 28) as usize;
                if a < 4 { self.close(a); }
            }
            if i == 3 { self.files_click(fs, x, y); }
            return;
        }
    }
    /// jaga semua jendela tetap terjangkau setelah resolusi berubah
    fn fit(&mut self, g: &Gfx) {
        for w in &mut self.win {
            w.x = w.x.clamp(0, (g.w - w.w).max(0));
            w.y = w.y.clamp(0, (g.h - 40 - w.h).max(0));
        }
        self.mx = self.mx.clamp(0, g.w - 1);
        self.my = self.my.clamp(0, g.h - 1);
        self.drag = None;
    }
    fn beep(&mut self) {
        if let Some(a) = &self.audio { a.play([2000, 6000, 14000][self.vol]); self.stop_at = tsc() + self.khz * 500; }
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
            match i { 0 => self.term(g, w, fs, t), 1 => self.settings(g, w), 2 => self.tasks(g, w), _ => self.files(g, w, fs) }
        }
        if let Some((i, at, opening)) = self.anim {
            let p = self.progress(at);
            let p = if opening { p } else { 256 - p };
            let w = self.win[i];
            let from = (i as i32 * 150 + 20, g.h - 40, 100, 20);
            let l = |a: i32, b: i32| a + (b - a) * p / 256;
            let (x, y, ww, hh) = (l(from.0, w.x), l(from.1, w.y), l(from.2, w.w), l(from.3, w.h));
            for (a, b, c, d) in [(x, y, ww, 3), (x, y + hh - 3, ww, 3), (x, y, 3, hh), (x + ww - 3, y, 3, hh)] { g.rect(a, b, c, d, ACC[self.acc]); }
        }
    }
    fn files(&self, g: &Gfx, w: Win, fs: &Fs) {
        g.rect(w.x, w.y + 32, w.w, w.h - 32, 0x1e1e2e);
        for (i, b) in ["Up", "+Dir", "+File", "Del", "Copy", "Cut", "Paste"].iter().enumerate() {
            let x = w.x + 6 + i as i32 * 72;
            g.rect(x, w.y + 36, 68, 28, 0x585b70);
            g.text(x + 6, w.y + 39, b.as_bytes(), 0xffffff);
        }
        for (row, i) in (1..64).filter(|&i| fs.n[i].used && fs.n[i].parent == fs.cwd).take(12).enumerate() {
            let y = w.y + 72 + row as i32 * 24;
            if i == self.sel { g.rect(w.x + 4, y, w.w - 8, 24, 0x45475a); }
            let x = g.text(w.x + 14, y + 1, fs.name(i), if fs.n[i].dir { BLUE } else { FG });
            if fs.n[i].dir { g.text(x, y + 1, b"/", BLUE); }
        }
        let s = self.sel;
        if s != 0 && fs.n[s].used && !fs.n[s].dir && fs.n[s].parent == fs.cwd {
            g.rect(w.x + 4, w.y + w.h - 34, w.w - 8, 1, 0x585b70);
            g.text(w.x + 14, w.y + w.h - 30, &fs.n[s].data[..fs.n[s].len.min(40)], YELLOW);
        }
    }
    fn term(&self, g: &Gfx, w: Win, fs: &Fs, t: &Term) {
        g.rect(w.x, w.y + 32, w.w, w.h - 32, 0x11111b);
        let mut v = Term { x: t.x, y: t.y, cells: t.cells };
        prompt(&mut v, fs);
        self.sh.render(&mut v, fs);
        for (y, row) in v.cells.iter().enumerate() { for (x, &(c, col)) in row.iter().enumerate() {
            if c != b' ' { g.glyph(MONO, 9, 20, w.x + 4 + x as i32 * 9, w.y + 36 + y as i32 * 20, c, col); }
        }}
    }
    fn settings(&self, g: &Gfx, w: Win) {
        let (bg, side, fg) = if self.light { (0xeff1f5, 0xdce0e8, 0x1e1e2e) } else { (0x1e1e2e, 0x181825, FG) };
        let slide = if self.tab_at == 0 { 0 } else { (256 - self.progress(self.tab_at)) / 6 };
        let (x, y) = (w.x + 170 + slide, w.y + 48);
        g.rect(w.x, w.y + 32, w.w, w.h - 32, bg);
        g.rect(w.x, w.y + 32, 150, w.h - 32, side);
        for (i, c) in CATS.iter().enumerate() {
            let cy = w.y + 32 + i as i32 * 40;
            if i == self.cat { g.rect(w.x, cy, 150, 40, ACC[self.acc]); }
            g.text(w.x + 16, cy + 9, c.as_bytes(), if i == self.cat { 0x11111b } else { fg });
        }
        match self.cat {
            0 => {
                self.options(g, x, y, b"Wallpaper color", &["Blue", "Purple", "Green", "Red"], self.wall, fg);
                self.options(g, x, y + 80, b"Accent color", &["Blue", "Purple", "Green", "Orange"], self.acc, fg);
                self.options(g, x, y + 160, b"Settings theme", &["Dark", "Light"], self.light as usize, fg);
            }
            1 => {
                self.options(g, x, y, b"VSync", &["On", "Off"], !self.vsync as usize, fg);
                if self.mmio != 0 { self.options(g, x, y + 80, b"Brightness", &["25%", "50%", "75%", "100%"], self.bright, fg); }
                else { g.text(x, y + 80, b"Unsupported GPU", fg); }
                num(g, x, y + 160, b"Width: ", g.w as u64, fg);
                num(g, x, y + 190, b"Height: ", g.h as u64, fg);
            }
            2 => {
                self.options(g, x, y, b"Pointer speed", &["Slow", "Mid", "Fast"], self.speed as usize - 1, fg);
                g.text(x, y + 80, if self.focal { b"Driver: FocalTech" } else { b"Driver: PS/2" }, fg);
                g.text(x, y + 110, b"F6 switches driver", fg);
            }
            3 if self.audio.is_some() => self.options(g, x, y, b"Volume (click = test tone)", &["Low", "Mid", "High"], self.vol, fg),
            3 => { g.text(x, y, b"No HDA audio found", fg); }
            _ => {
                g.text(x, y, b"Kontol OS 0.3", fg);
                num(g, x, y + 30, b"RAM (MB): ", self.ram, fg);
                g.text(x, y + 60, b"Kernel: Rust, x86_64", fg);
                self.options(g, x, y + 100, b"Panic test (click twice)", &["panic", "ud2", "#PF", "#GP"], self.armed, fg);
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
            let (cx, cy) = (x + (i % 2) as i32 * 246, y + 28 + (i / 2) as i32 * 24);
            num(g, cx, cy, b"CPU ", i as u64, FG);
            g.rect(cx + 70, cy + 5, 100, 12, 0x45475a);
            g.rect(cx + 70, cy + 5, self.load[i] as i32, 12, GREEN);
            num(g, cx + 176, cy, b"", self.load[i], FG);
        }
        num(g, x, y + 126, b"Total RAM (MB): ", self.ram, FG);
        num(g, x + 250, y + 126, b"Kernel (MB): ", self.kmem, FG);
        num(g, x, y + 152, b"Frames/sec: ", self.fps, FG);
        num(g, x + 250, y + 152, b"Frame (us): ", self.us, FG);
        num(g, x, y + 178, b"Uptime (s): ", self.up, FG);
        g.text(x, y + 204, if self.mmio != 0 { b"iGPU: Intel Ivy Bridge" } else { b"iGPU: framebuffer only" }, FG);
        g.text(x + 250, y + 204, if self.audio.is_some() { b"Audio: HDA active" } else { b"Audio: none" }, FG);
        g.text(x, y + 240, b"Apps", ACC[self.acc]);
        for (i, v) in self.pkt.iter().enumerate() { num(g, x + i as i32 * 52, y + 266, b"", *v as u64, FG); }
        num(g, x + 340, y + 266, b"Dropped: ", self.bad, FG);
        for (i, a) in APPS.iter().enumerate() {
            let ay = w.y + 362 + i as i32 * 28;
            g.text(x, ay, a.as_bytes(), FG);
            g.text(x + 180, ay, if self.win[i].open { b"running" } else { b"closed" }, FG);
            if self.win[i].open { g.rect(w.x + w.w - 100, ay - 1, 80, 24, 0x585b70); g.text(w.x + w.w - 88, ay, b"End", 0xffffff); }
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
    let publish = |g: &Gfx| for (a, v) in idt::FB.iter().zip([g.fb, g.pitch, g.w as usize, g.h as usize, g.bytes]) { a.store(v, core::sync::atomic::Ordering::SeqCst) };
    publish(&g);
    unsafe { idt::init() }
    let khz = tsc_khz();
    let mut native = if g.bytes == 4 { Native::find(intel_mmio()) } else { None };
    if let Some(n) = &mut native { n.set(true, &mut g); }
    publish(&g);
    unsafe { write_combine(g.fb, 1920 * 1088 * 4); smp::start(rsdp, khz) }
    // animasi boot
    for step in 0..=40 {
        g.rect(0, 0, g.w, g.h, 0x11111b);
        let c = (step * 10).min(255) as u32;
        g.text(g.w / 2 - 52, g.h / 2 - 40, b"Kontol OS", c << 16 | c << 8 | c);
        g.rect(g.w / 2 - 100, g.h / 2, 200, 6, 0x313244);
        g.rect(g.w / 2 - 100, g.h / 2, step * 5, 6, 0x89b4fa);
        g.present();
        let t0 = tsc(); while tsc() - t0 < khz * 20 {}
    }
    let mut pad = input::Pad::new(khz, unsafe { input::has_focaltech(rsdp) });
    fs.create(b"home", true);
    t.print(b"Kontol OS - type 'help'\n", GREEN);
    extern "C" { static kernel_end: u8; }
    let kmem = (unsafe { core::ptr::addr_of!(kernel_end) } as u64 - 0x100000) >> 20;
    let w = |x, y, w, h, open| Win { x, y, w, h, open };
    let mut u = Ui { anim: None, tab_at: 0, sel: 0, clip: None, win: [w(20, 20, 638, 440, true), w(340, 200, 560, 380, false), w(250, 60, 520, 480, false), w(180, 80, 520, 400, false)], z: [3, 2, 1, 0],
        mx: g.w / 2, my: g.h / 2, drag: None, cat: 0, wall: 0, acc: 0, light: false, speed: 2, vsync: true,
        mmio: intel_mmio(), ram: (ram + (1 << 20) - 1) >> 20, kmem, audio: find_audio(), vol: 1, bright: 3, stop_at: 0, khz,
        up: 0, fps: 0, frames: 0, us: 0, load: [0; smp::MAX], sh: shell::Sh::NEW, armed: 9, pkt: [0; 6], bad: 0, focal: pad.focal };
    u.fit(&g);
    u.mx = g.w / 2; u.my = g.h / 2;
    let (mut shift, mut caps, mut down, mut dirty) = (false, false, false, true);
    let mut second = tsc();
    let (mut shown, mut bsp) = ((0, 0), 0u64);
    let (mut rx, mut ry) = (0i32, 0i32);
    loop {
        input::poll();
        while let Some((b, aux, at)) = input::pop() {
            let t0 = tsc();
            if aux {
                let ev = pad.feed(b, at);
                u.bad = pad.bad;
                let Some(e) = ev else { continue };
                u.pkt = pad.pkt;
                // unit FocalTech jauh lebih rapat daripada count PS/2
                let div = if pad.focal { 4 } else { 2 };
                rx += e.dx * u.speed; ry += e.dy * u.speed;
                u.mx = (u.mx + rx / div).clamp(0, g.w - 1);
                u.my = (u.my + ry / div).clamp(0, g.h - 1);
                rx %= div; ry %= div;
                if e.tap || (e.down && !down) { u.click(&g, fs); dirty = true; }
                if !e.down { u.drag = None; }
                down = e.down;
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
                    if let Some(n) = &mut native { let on = !n.on; n.set(on, &mut g); publish(&g); u.fit(&g); }
                }
                else if (0x13..=0x15).contains(&c) { u.open((c - 0x13) as usize) }
                else if c == 0x17 { u.open(3) }
                else if c == 0x18 { let f = !pad.focal; pad.setup(f); u.focal = pad.focal; down = false; u.drag = None; }
                else if let Some(top) = u.top() {
                    if c == 27 { u.close(top) }
                    else if top == 1 { match c { 0x11 => u.set_cat((u.cat + 4) % 5), 0x12 => u.set_cat((u.cat + 1) % 5), _ => {} } }
                    else if top == 0 { u.sh.key(t, fs, c) }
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
            input::poll();
            g.present();
            u.us = (tsc() - t0) * 1000 / khz;
            u.frames += 1;
            shown = (u.mx, u.my);
            g.cursor(shown, shown);
            // terus gambar selama animasi berjalan
            dirty = false;
            if let Some((_, at, _)) = u.anim { dirty = true; if u.progress(at) >= 256 { u.anim = None; } }
            if u.tab_at != 0 { dirty = true; if u.progress(u.tab_at) >= 256 { u.tab_at = 0; } }
        } else if shown != (u.mx, u.my) {
            g.cursor(shown, (u.mx, u.my));
            shown = (u.mx, u.my);
        }
        core::hint::spin_loop();
    }
}
