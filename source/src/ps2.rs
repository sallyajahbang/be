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

// One status read takes about 1 us, so these limits are real-time-ish.
fn wait_write() {
    for _ in 0..500_000 { if unsafe { inb(0x64) } & 2 == 0 { break } }
}

fn read(limit: u32) -> Option<u8> {
    for _ in 0..limit {
        if unsafe { inb(0x64) } & 1 != 0 { return Some(unsafe { inb(0x60) }) }
    }
    None
}

fn write(port: u16, v: u8) {
    wait_write();
    unsafe { outb(port, v) }
}

fn flush() {
    for _ in 0..64 { if read(2_000).is_none() { break } }
}

/// Sends a byte to the touchpad and waits for its ACK.
fn command(v: u8) -> bool {
    for _ in 0..3 {
        write(0x64, 0xd4);
        write(0x60, v);
        match read(500_000) {
            Some(0xfa) => return true,
            Some(0xfe) => continue, // resend request
            _ => return false,
        }
    }
    false
}

pub fn init_mouse() {
    flush();
    write(0x64, 0xa8);
    write(0x64, 0x20);
    let cfg = read(500_000).unwrap_or(0x47) & !0x20;
    write(0x64, 0x60);
    write(0x60, cfg);
    // A full reset drops any vendor mode (4/6-byte packets) the firmware left on.
    if command(0xff) {
        read(3_000_000); // self-test result 0xAA
        read(500_000); // device id
    }
    for v in [0xf6, 0xe8, 0x02, 0xf3, 80, 0xf4] { command(v); }
    flush();
}

#[derive(Default)]
pub struct Mouse { packet: [u8; 3], n: usize, last: u64 }

impl Mouse {
    /// True between packets, when it is safe to spend time drawing.
    pub fn idle(&self, now: u64) -> bool { self.n == 0 || now - self.last > STALE }

    /// Returns (dx, dy, buttons) once a full packet arrives; bit 0 left, bit 1 right.
    pub fn feed(&mut self, b: u8, now: u64) -> Option<(i32, i32, u8)> {
        // A long gap means a byte was lost: start over instead of staying shifted.
        if now - self.last > STALE { self.n = 0 }
        self.last = now;
        if self.n == 0 && b & 0xc8 != 0x08 { return None }
        self.packet[self.n] = b;
        self.n += 1;
        if self.n < 3 { return None }
        self.n = 0;
        let [f, x, y] = self.packet;
        let dx = x as i32 - if f & 0x10 != 0 { 256 } else { 0 };
        let dy = y as i32 - if f & 0x20 != 0 { 256 } else { 0 };
        // Gentle acceleration: precise when slow, quicker when swiping.
        let speed = |d: i32| if d.abs() > 6 { d * 2 - 6 * d.signum() } else { d };
        Some((speed(dx), -speed(dy), f & 3))
    }
}

/// About 25-50 ms of TSC cycles.
const STALE: u64 = 60_000_000;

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

/// (day, month, year) from the hardware clock.
pub fn date() -> (u8, u8, u8) {
    let bin = cmos(0x0b) & 4 != 0;
    let conv = |v: u8| if bin { v } else { (v >> 4) * 10 + (v & 15) };
    (conv(cmos(7)), conv(cmos(8)), conv(cmos(9)))
}

pub unsafe fn inl(port: u16) -> u32 {
    let v: u32;
    unsafe { asm!("in eax, dx", out("eax") v, in("dx") port) };
    v
}

pub unsafe fn outl(port: u16, v: u32) {
    unsafe { asm!("out dx, eax", in("dx") port, in("eax") v) };
}

fn tsc() -> u64 { unsafe { core::arch::x86::_rdtsc() } }

static mut PER_MS: u64 = 1_800_000;

/// Measures the CPU timestamp rate against a 50 ms one-shot of PIT channel 2.
pub fn calibrate() {
    unsafe {
        outb(0x61, (inb(0x61) & !2) | 1);
        outb(0x43, 0xb0);
        outb(0x42, (59659u16 & 0xff) as u8);
        outb(0x42, (59659u16 >> 8) as u8);
        let start = tsc();
        for _ in 0..1_000_000 {
            if inb(0x61) & 0x20 != 0 {
                let per = (tsc() - start) / 50;
                if per > 100_000 { PER_MS = per }
                return;
            }
        }
    }
}

pub fn millis() -> u32 { (tsc() / unsafe { PER_MS }) as u32 }

pub fn delay_ms(ms: u32) {
    let start = millis();
    while millis().wrapping_sub(start) < ms { core::hint::spin_loop() }
}
