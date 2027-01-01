#![no_std]
#![no_main]

use core::arch::{asm, global_asm};
use core::ptr::{addr_of_mut, read_unaligned};

mod fs;
mod gfx;
mod shell;

// Header Multiboot2 + entry point. GRUB masuk dalam mode 32-bit (BIOS maupun EFI).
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
stack_bottom: .skip 65536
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

unsafe fn inb(port: u16) -> u8 {
    let value: u8;
    unsafe { asm!("in al, dx", out("al") value, in("dx") port) };
    value
}

unsafe fn outb(port: u16, value: u8) {
    unsafe { asm!("out dx, al", in("dx") port, in("al") value) };
}

pub fn reboot() -> ! {
    unsafe { outb(0x64, 0xfe) };
    halt()
}

#[derive(Clone, Copy)]
pub enum Key { Char(u8), Enter, Back, Del, Tab, Left, Right, Up, Down, Home, End, ClearScreen, Cancel }

// Scancode set 1, layout US.
const LOWER: &[u8; 58] = b"\0\x001234567890-=\0\0qwertyuiop[]\0\0asdfghjkl;'`\0\\zxcvbnm,./\0*\0 ";
const UPPER: &[u8; 58] = b"\0\0!@#$%^&*()_+\0\0QWERTYUIOP{}\0\0ASDFGHJKL:\"~\0|ZXCVBNM<>?\0*\0 ";

#[derive(Default)]
struct Kbd { shift: u8, ctrl: bool, caps: bool, ext: bool }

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
            _ => {}
        }
        if !down { return None }
        Some(match code {
            0x3a => { self.caps = !self.caps; return None }
            0x1c => Key::Enter,
            0x0e => Key::Back,
            0x0f => Key::Tab,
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
                    return match low { b'l' => Some(Key::ClearScreen), b'c' => Some(Key::Cancel), _ => None };
                }
                let mut upper = self.shift != 0;
                if low.is_ascii_lowercase() { upper ^= self.caps }
                Key::Char(if upper { UPPER[code as usize] } else { low })
            }
        })
    }
}

static mut FS: fs::Fs = fs::Fs::new();

#[no_mangle]
extern "C" fn kmain(magic: u32, info: *const u8) -> ! {
    if magic != 0x36d76289 {
        halt();
    }
    let mut term = None;
    unsafe {
        let mut tag = info.add(8);
        loop {
            let kind = read_unaligned(tag as *const u32);
            let size = read_unaligned(tag.add(4) as *const u32) as usize;
            if kind == 0 {
                break;
            }
            if kind == 8 {
                let addr = read_unaligned(tag.add(8) as *const u64);
                let bpp = *tag.add(28) as usize;
                if (bpp == 32 || bpp == 24) && addr < 0xffff_0000 {
                    term = Some(gfx::Term::new(
                        addr as usize as *mut u8,
                        read_unaligned(tag.add(16) as *const u32) as usize,
                        read_unaligned(tag.add(20) as *const u32) as usize,
                        read_unaligned(tag.add(24) as *const u32) as usize,
                        bpp,
                    ));
                }
            }
            tag = tag.add((size + 7) & !7);
        }
    }
    let Some(mut t) = term else { halt() };

    let mut shell = shell::Shell::new(unsafe { &mut *addr_of_mut!(FS) });
    t.print(b"SallyOS 0.3", gfx::PURPLE);
    t.print(b"  ketik help\n", gfx::DIM);
    shell.prompt(&mut t);
    let mut kbd = Kbd::default();
    loop {
        t.flush();
        unsafe {
            let status = inb(0x64);
            if status & 1 == 0 {
                core::hint::spin_loop();
                continue;
            }
            let code = inb(0x60);
            if status & 0x20 != 0 {
                continue; // data touchpad
            }
            if let Some(key) = kbd.decode(code) {
                shell.key(key, &mut t);
            }
        }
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
