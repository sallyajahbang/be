//! i8042 keyboard + PS/2 mouse (touchpad) driver, polled.
use core::arch::asm;

pub unsafe fn inb(port: u16) -> u8 {
    let v: u8;
    unsafe { asm!("in al, dx", out("al") v, in("dx") port) };
    v
}

pub unsafe fn outb(port: u16, v: u8) {
    unsafe { asm!("out dx, al", in("dx") port, in("al") v) };
}

fn wait_write() {
    for _ in 0..100_000 { if unsafe { inb(0x64) } & 2 == 0 { break } }
}

fn read() -> u8 {
    for _ in 0..100_000 { if unsafe { inb(0x64) } & 1 != 0 { break } }
    unsafe { inb(0x60) }
}

fn write(port: u16, v: u8) {
    wait_write();
    unsafe { outb(port, v) }
}

pub fn init_mouse() {
    unsafe { for _ in 0..32 { if inb(0x64) & 1 == 0 { break } inb(0x60); } }
    write(0x64, 0xa8);
    write(0x64, 0x20);
    let cfg = read() & !0x20;
    write(0x64, 0x60);
    write(0x60, cfg);
    for cmd in [0xf6, 0xf4] {
        write(0x64, 0xd4);
        write(0x60, cmd);
        read();
    }
}

#[derive(Default)]
pub struct Mouse { packet: [u8; 3], n: usize }

impl Mouse {
    /// Returns (dx, dy, left button) once a full packet arrives.
    pub fn feed(&mut self, b: u8) -> Option<(i32, i32, bool)> {
        if self.n == 0 && b & 8 == 0 { return None }
        self.packet[self.n] = b;
        self.n += 1;
        if self.n < 3 { return None }
        self.n = 0;
        let [f, x, y] = self.packet;
        if f & 0xc0 != 0 { return None }
        let dx = x as i32 - if f & 0x10 != 0 { 256 } else { 0 };
        let dy = y as i32 - if f & 0x20 != 0 { 256 } else { 0 };
        Some((dx, -dy, f & 1 != 0))
    }
}

fn cmos(reg: u8) -> u8 {
    unsafe { outb(0x70, reg); inb(0x71) }
}

/// (hour, minute, second) from the hardware clock.
pub fn time() -> (u8, u8, u8) {
    while cmos(0x0a) & 0x80 != 0 {}
    let bin = cmos(0x0b) & 4 != 0;
    let conv = |v: u8| if bin { v } else { (v >> 4) * 10 + (v & 15) };
    (conv(cmos(4) & 0x7f), conv(cmos(2)), conv(cmos(0)))
}
