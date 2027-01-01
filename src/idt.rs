//! Exception CPU dan panic ditampilkan di layar, bukan triple fault / diam.
use core::arch::{asm, global_asm};
use core::fmt::Write;
use crate::{inb, outb};
use core::sync::atomic::{AtomicUsize, Ordering::SeqCst};

global_asm!(r#"
.section .text
.irp n,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31
isr_\n:
  mov edi, \n
  mov rsi, rsp
  and rsp, -16
  call fault
.endr
.section .rodata
.balign 8
.global isr_table
isr_table:
.irp n,0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31
  .quad isr_\n
.endr
.section .text
"#);

static mut IDT: [[u64; 2]; 32] = [[0; 2]; 32];
/// framebuffer: alamat, pitch, lebar, tinggi, byte per piksel
pub static FB: [AtomicUsize; 5] = [AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0)];

#[repr(C, packed)]
struct Ptr { limit: u16, base: u64 }

pub unsafe fn init() {
    extern "C" { static isr_table: [u64; 32]; }
    let idt = &mut *core::ptr::addr_of_mut!(IDT);
    for (e, &a) in idt.iter_mut().zip(isr_table.iter()) {
        *e = [(a & 0xffff) | 8 << 16 | 0x8e00 << 32 | (a >> 16 & 0xffff) << 48, a >> 32];
    }
    load();
}
/// Dipanggil tiap core: GDT BSP (selector 8 = kode 64-bit) lalu IDT.
pub unsafe fn load() {
    extern "C" { static gdtr: u8; }
    asm!("lgdt [{}]", in(reg) core::ptr::addr_of!(gdtr));
    let p = Ptr { limit: 32 * 16 - 1, base: core::ptr::addr_of!(IDT) as u64 };
    asm!("lidt [{}]", in(reg) &p);
}

struct Buf { b: [u8; 400], n: usize }
impl Write for Buf {
    fn write_str(&mut self, s: &str) -> core::fmt::Result {
        for &c in s.as_bytes() { if self.n < self.b.len() { self.b[self.n] = c; self.n += 1; } }
        Ok(())
    }
}

fn draw(x0: usize, y: usize, s: &[u8], col: u32, bg: u32) {
    let [fb, pitch, w, h, bytes] = [0, 1, 2, 3, 4].map(|i| FB[i].load(SeqCst));
    let put = |x: usize, y: usize, c: u32| if fb != 0 && x < w && y < h {
        for k in 0..bytes { unsafe { core::ptr::write_volatile((fb + y * pitch + x * bytes + k) as *mut u8, (c >> (k * 8)) as u8) } }
    };
    let mut x = x0;
    for &ch in s {
        let o = (ch.clamp(32, 126) - 32) as usize * (1 + 18 * 22);
        let adv = crate::UI[o] as usize;
        for j in 0..22 { for i in 0..adv.min(18) { put(x + i, y + j, if crate::UI[o + 1 + j * 18 + i] > 100 { col } else { bg }) } }
        x += adv;
    }
}
fn fill(y0: usize, y1: usize, c: u32) {
    let [fb, pitch, w, h, bytes] = [0, 1, 2, 3, 4].map(|i| FB[i].load(SeqCst));
    if fb == 0 { return; }
    for y in y0..y1.min(h) { for x in 0..w { for k in 0..bytes {
        unsafe { core::ptr::write_volatile((fb + y * pitch + x * bytes + k) as *mut u8, (c >> (k * 8)) as u8) }
    }}}
}
fn hex(y: usize, label: &[u8], v: u64, bg: u32) {
    let mut h = [0u8; 16];
    for i in 0..16 { h[i] = b"0123456789abcdef"[(v >> (60 - i * 4) & 15) as usize]; }
    draw(40, y, label, 0xffffff, bg);
    draw(150, y, &h, 0xffffff, bg);
}

static PANICKED: AtomicUsize = AtomicUsize::new(0);
const BG: u32 = 0x7a1f2b;

fn reboot() -> ! {
    for _ in 0..100000 { if inb(0x64) & 2 == 0 { break; } }
    outb(0x64, 0xfe);
    outb(0xcf9, 6);
    loop { unsafe { asm!("hlt") } }
}

/// Layar panic + menu. Interrupt mati, jadi keyboard dibaca langsung (polling).
fn screen(title: &[u8], msg: &[u8], regs: &[(&[u8], u64)]) -> ! {
    // panic di dalam panic: berhenti saja
    if PANICKED.swap(1, SeqCst) != 0 { loop { unsafe { asm!("cli", "hlt") } } }
    unsafe { asm!("cli") }
    let h = FB[3].load(SeqCst);
    fill(0, h, BG);
    draw(40, 30, title, 0xffffff, BG);
    for (n, line) in msg.split(|&c| c == b'\n').take(4).enumerate() { draw(40, 66 + n * 26, line, 0xf9e2af, BG); }
    const ITEMS: [&[u8]; 3] = [b" Reboot ", b" Show details ", b" Halt "];
    let (mut sel, mut details) = (0usize, false);
    loop {
        fill(190, 310, BG);
        for (i, item) in ITEMS.iter().enumerate() {
            let on = i == sel;
            draw(40, 190 + i * 30, item, if on { BG } else { 0xffffff }, if on { 0xffffff } else { BG });
        }
        draw(40, 286, b"Up/Down + Enter, or press 1 2 3", 0xcccccc, BG);
        fill(320, 320 + 30 * 8, BG);
        if details {
            for (n, &(l, v)) in regs.iter().enumerate() { hex(320 + n * 26, l, v, BG); }
        }
        let key = loop {
            let st = inb(0x64);
            if st & 1 == 0 { core::hint::spin_loop(); continue; }
            let k = inb(0x60);
            if st & 0x20 == 0 && matches!(k, 0x48 | 0x50 | 0x1c | 2..=4) { break k; }
        };
        let choice = match key {
            0x48 => { sel = (sel + 2) % 3; continue; }
            0x50 => { sel = (sel + 1) % 3; continue; }
            0x1c => sel,
            k => { sel = k as usize - 2; sel }
        };
        match choice {
            0 => reboot(),
            1 => details = !details,
            _ => {
                fill(0, h, 0);
                draw(40, 30, b"System halted. Hold the power button to turn off.", 0xffffff, 0);
                loop { unsafe { asm!("hlt") } }
            }
        }
    }
}

fn registers(code: u64, rip: u64) -> [(&'static [u8], u64); 6] {
    let (cr0, cr2, cr3, cr4): (u64, u64, u64, u64);
    unsafe { asm!("mov {}, cr0", "mov {}, cr2", "mov {}, cr3", "mov {}, cr4", out(reg) cr0, out(reg) cr2, out(reg) cr3, out(reg) cr4) }
    [(b"error", code), (b"rip", rip), (b"cr0", cr0), (b"cr2", cr2), (b"cr3", cr3), (b"cr4", cr4)]
}

#[no_mangle]
extern "C" fn fault(vector: u64, sp: *const u64) -> ! {
    let has_code = matches!(vector, 8 | 10..=14 | 17 | 21);
    let (code, rip) = unsafe { if has_code { (*sp, *sp.add(1)) } else { (0, *sp) } };
    let name = match vector { 0 => "divide error", 6 => "invalid opcode", 8 => "double fault", 13 => "general protection", 14 => "page fault", _ => "exception" };
    let mut m = Buf { b: [0; 400], n: 0 };
    let _ = write!(m, "CPU exception {}: {}", vector, name);
    screen(b"KERNEL PANIC", &m.b[..m.n], &registers(code, rip))
}

#[panic_handler]
fn panic(i: &core::panic::PanicInfo) -> ! {
    let mut m = Buf { b: [0; 400], n: 0 };
    let _ = write!(m, "{}", i);
    screen(b"KERNEL PANIC", &m.b[..m.n], &registers(0, 0))
}
