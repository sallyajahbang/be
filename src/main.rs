#![no_std]
#![no_main]
use core::arch::{asm, global_asm};
use core::ptr::{addr_of_mut, read_unaligned, write_volatile};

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

static FONT: &[u8] = include_bytes!("../font.psf");
const BG: u32 = 0x11111b;
const FG: u32 = 0xcdd6f4;
const GREEN: u32 = 0xa6e3a1;
const RED: u32 = 0xf38ba8;
const BLUE: u32 = 0x89b4fa;
const YELLOW: u32 = 0xf9e2af;
const COLS: usize = 170;
const ROWS: usize = 48;
const CMDS: [&str; 12] = ["help","ls","cd","pwd","mkdir","touch","cat","write","rm","clear","about","reboot"];

struct Term { fb: usize, pitch: usize, w: usize, h: usize, x: usize, y: usize, cells: [[(u8, u32); COLS]; ROWS] }
static mut TERM: Term = Term { fb: 0, pitch: 0, w: 80, h: 25, x: 0, y: 0, cells: [[(b' ', 0); COLS]; ROWS] };

impl Term {
    fn draw(&self, x: usize, y: usize) {
        let (c, col) = self.cells[y][x];
        let (off, size) = if FONT[0] == 0x36 { (4, FONT[3] as usize) } else {
            (u32::from_le_bytes([FONT[8],FONT[9],FONT[10],FONT[11]]) as usize, FONT[20] as usize) };
        for row in 0..16 {
            let bits = if row < size { FONT[off + c as usize * size + row] } else { 0 };
            for b in 0..8 {
                let p = self.fb + (y * 16 + row) * self.pitch + (x * 8 + b) * 4;
                unsafe { write_volatile(p as *mut u32, if bits & (0x80 >> b) != 0 { col } else { BG }) }
            }
        }
    }
    fn set(&mut self, x: usize, y: usize, v: (u8, u32)) {
        if self.cells[y][x] != v { self.cells[y][x] = v; self.draw(x, y); }
    }
    fn newline(&mut self) {
        self.x = 0;
        if self.y + 1 < self.h { self.y += 1; return; }
        for y in 0..self.h { for x in 0..self.w {
            let v = if y + 1 < self.h { self.cells[y + 1][x] } else { (b' ', FG) };
            self.set(x, y, v);
        }}
    }
    fn put(&mut self, c: u8, col: u32) {
        if c == b'\n' { return self.newline(); }
        if self.x >= self.w { self.newline(); }
        self.set(self.x, self.y, (c, col));
        self.x += 1;
    }
    fn print(&mut self, s: &[u8], col: u32) { for &c in s { self.put(c, col) } }
    fn clear(&mut self) {
        for y in 0..self.h { for x in 0..self.w { self.cells[y][x] = (b' ', FG); self.draw(x, y); } }
        self.x = 0; self.y = 0;
    }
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

// Keyboard PS/2, scancode set 1
fn key(shift: &mut bool, caps: &mut bool) -> u8 {
    const LO: &[u8] = b"\0\x1b1234567890-=\x08\tqwertyuiop[]\n\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
    const HI: &[u8] = b"\0\x1b!@#$%^&*()_+\x08\tQWERTYUIOP{}\n\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";
    loop {
        let st = inb(0x64);
        if st & 1 == 0 { core::hint::spin_loop(); continue; }
        let s = inb(0x60);
        if st & 0x20 != 0 { continue; } // data touchpad
        match s {
            0x2a | 0x36 => *shift = true,
            0xaa | 0xb6 => *shift = false,
            0x3a => *caps = !*caps,
            0x48 => return 0x11, // panah atas
            _ if (s as usize) < LO.len() => {
                let mut c = if *shift { HI[s as usize] } else { LO[s as usize] };
                if *caps && c.is_ascii_alphabetic() { c ^= 0x20; }
                if c != 0 { return c; }
            }
            _ => {}
        }
    }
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

fn redraw(t: &mut Term, start: usize, line: &[u8]) {
    t.x = start;
    let (cmd, _) = split(line);
    let ok = CMDS.iter().any(|c| c.as_bytes() == cmd);
    let max = t.w - 1;
    for x in start..max {
        let i = x - start;
        let v = if i < line.len() {
            (line[i], if i < cmd.len() { if ok { GREEN } else { RED } } else { YELLOW })
        } else { (b' ', FG) };
        t.set(x, t.y, v);
    }
    t.x = start + line.len();
    let (x, y) = (t.x, t.y);
    t.set(x, y, (b'_', FG));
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
        b"help" => { t.print(b"help ls cd pwd mkdir touch cat write <file> <teks> rm clear about reboot\nTab = lengkapi, panah atas = ulangi\n", FG); true }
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
        b"about" => { t.print(b"x200os 0.1 - kernel Rust untuk Asus X200CA\n", GREEN); true }
        b"reboot" => { outb(0x64, 0xfe); outb(0xcf9, 6); true }
        _ => false,
    };
    if !ok { t.print(b"gagal: perintah atau nama tidak valid\n", RED); }
}

#[no_mangle]
extern "C" fn kmain(mbi: usize) -> ! {
    let (t, fs) = unsafe { (&mut *addr_of_mut!(TERM), &mut *addr_of_mut!(FS)) };
    // cari tag framebuffer (tipe 8)
    let mut p = mbi + 8;
    loop {
        let (ty, size) = unsafe { (read_unaligned(p as *const u32), read_unaligned((p + 4) as *const u32) as usize) };
        if ty == 0 { break; }
        if ty == 8 { unsafe {
            if *((p + 28) as *const u8) == 32 {
                t.fb = read_unaligned((p + 8) as *const u64) as usize;
                t.pitch = read_unaligned((p + 16) as *const u32) as usize;
                t.w = (read_unaligned((p + 20) as *const u32) as usize / 8).min(COLS);
                t.h = (read_unaligned((p + 24) as *const u32) as usize / 16).min(ROWS);
            }
        }}
        p += (size + 7) & !7;
    }
    if t.fb == 0 { loop { unsafe { asm!("hlt") } } }
    t.clear();
    t.print(b"x200os - ketik 'help'\n", GREEN);
    fs.create(b"home", true);
    let (mut shift, mut caps) = (false, false);
    let mut last = [0u8; 64];
    let mut last_len = 0;
    loop {
        if fs.cwd == 0 { t.put(b'/', BLUE) } path(t, fs, fs.cwd);
        t.print(b" > ", GREEN);
        let start = t.x;
        let (mut line, mut len) = ([0u8; 64], 0);
        loop {
            redraw(t, start, &line[..len]);
            match key(&mut shift, &mut caps) {
                b'\n' => break,
                8 => len = len.saturating_sub(1),
                b'\t' => complete(fs, &mut line, &mut len),
                0x11 => { line = last; len = last_len; }
                c if c >= 32 && len < 60 && start + len + 2 < t.w => { line[len] = c; len += 1; }
                _ => {}
            }
        }
        let (x, y) = (start + len, t.y);
        t.set(x, y, (b' ', FG));
        t.newline();
        last = line; last_len = len;
        run(t, fs, &line[..len]);
    }
}

#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop { unsafe { asm!("hlt") } } }
