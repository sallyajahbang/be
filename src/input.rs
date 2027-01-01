//! Keyboard + touchpad lewat i8042.
//! FocalTech (banyak di laptop ASUS) memakai paket 6 byte sendiri, mengikuti
//! drivers/input/mouse/focaltech.c di Linux. Lainnya: PS/2 relatif 3 byte.
use crate::{inb, outb, smp::tsc};

static mut Q: [(u8, bool, u64); 512] = [(0, false, 0); 512];
static mut HEAD: usize = 0;
static mut TAIL: usize = 0;

/// Kuras controller ke antrean. Dipanggil juga saat menunggu vblank supaya
/// touchpad tidak overflow ketika kernel sedang menggambar. Hanya core 0.
pub fn poll() {
    for _ in 0..32 {
        let st = inb(0x64);
        if st & 1 == 0 { return; }
        let b = inb(0x60);
        unsafe {
            if (HEAD + 1) % 512 != TAIL { Q[HEAD] = (b, st & 0x20 != 0, tsc()); HEAD = (HEAD + 1) % 512; }
        }
    }
}
pub fn pop() -> Option<(u8, bool, u64)> {
    unsafe {
        if TAIL == HEAD { return None; }
        let v = Q[TAIL];
        TAIL = (TAIL + 1) % 512;
        Some(v)
    }
}

fn wait_in() { for _ in 0..100000 { if inb(0x64) & 2 == 0 { break; } } }
fn read_ms(khz: u64, ms: u64) -> Option<u8> {
    let t = tsc();
    while tsc() - t < khz * ms { if inb(0x64) & 1 != 0 { return Some(inb(0x60)); } }
    None
}
fn cmd(khz: u64, v: u8) -> bool {
    wait_in(); outb(0x64, 0xd4); wait_in(); outb(0x60, v);
    for _ in 0..8 { match read_ms(khz, 100) { Some(0xfa) => return true, None => break, _ => {} } }
    false
}
fn reset(khz: u64) {
    cmd(khz, 0xf5);
    cmd(khz, 0xff);
    for _ in 0..4 { if read_ms(khz, 1000) == Some(0xaa) { break; } }
    read_ms(khz, 100);
}

#[derive(Clone, Copy)]
pub struct Event { pub dx: i32, pub dy: i32, pub down: bool, pub tap: bool }

pub struct Pad {
    pub focal: bool, pub pkt: [u8; 6], pub bad: u64,
    n: usize, last: u64, khz: u64,
    fingers: u8, pos: [Option<(i32, i32)>; 5], down: bool,
    touch_at: u64, moved: i32, max_fingers: u32,
}

impl Pad {
    pub fn new(khz: u64, focal: bool) -> Pad {
        wait_in(); outb(0x64, 0xa8);
        wait_in(); outb(0x64, 0x20);
        let c = read_ms(khz, 100).unwrap_or(0x47) & !0x20;
        wait_in(); outb(0x64, 0x60); wait_in(); outb(0x60, c);
        let mut p = Pad { focal, pkt: [0; 6], bad: 0, n: 0, last: 0, khz, fingers: 0, pos: [None; 5], down: false, touch_at: 0, moved: 0, max_fingers: 0 };
        p.setup(focal);
        p
    }
    pub fn setup(&mut self, focal: bool) {
        let k = self.khz;
        reset(k);
        self.focal = focal && {
            [0u8, 0, 0, 1].iter().all(|&v| cmd(k, 0xf8) && cmd(k, v)) && cmd(k, 0xe6) && cmd(k, 0xf4)
        };
        if !self.focal {
            if focal { reset(k); }
            // sample rate 100, resolusi 4 count/mm, skala 1:1
            for v in [0xf6, 0xf3, 100, 0xe8, 2, 0xe6, 0xf4] { cmd(k, v); }
        }
        while read_ms(k, 20).is_some() {}
        self.n = 0; self.fingers = 0; self.pos = [None; 5]; self.down = false;
    }
    pub fn feed(&mut self, b: u8, at: u64) -> Option<Event> {
        if at.wrapping_sub(self.last) > self.khz * 50 { self.n = 0; }
        self.last = at;
        let header_ok = if self.focal { matches!(b & 0x0f, 3 | 6 | 9) } else { b & 0x08 != 0 };
        if self.n == 0 && !header_ok { self.bad += 1; return None; }
        self.pkt[self.n] = b;
        self.n += 1;
        if self.n < if self.focal { 6 } else { 3 } { return None; }
        self.n = 0;
        if self.focal { self.focaltech(at) } else { self.relative() }
    }
    fn relative(&mut self) -> Option<Event> {
        let p = self.pkt;
        // overflow: buang SATU paket utuh (dulu cuma 1 byte, sinkronisasi jadi kacau)
        if p[0] & 0xc0 != 0 { self.bad += 1; return None; }
        let dx = p[1] as i32 - ((p[0] as i32) << 4 & 0x100);
        let dy = p[2] as i32 - ((p[0] as i32) << 3 & 0x100);
        Some(Event { dx, dy: -dy, down: p[0] & 1 != 0, tap: false })
    }
    fn focaltech(&mut self, at: u64) -> Option<Event> {
        let p = self.pkt;
        let primary = |f: u8| (0..5).find(|&i| f & 1 << i != 0);
        let main = primary(self.fingers);
        let (mut dx, mut dy, mut tap) = (0, 0, false);
        match p[0] & 0x0f {
            3 => {
                self.down = p[0] & 0x10 != 0;
                let now = p[1] & 0x1f;
                if self.fingers == 0 && now != 0 { self.touch_at = at; self.moved = 0; self.max_fingers = 0; }
                if self.fingers != 0 && now == 0 {
                    tap = self.max_fingers == 1 && self.moved < 40 && at - self.touch_at < self.khz * 200 && !self.down;
                }
                self.max_fingers = self.max_fingers.max(now.count_ones());
                for i in 0..5 { if now & 1 << i == 0 { self.pos[i] = None; } }
                self.fingers = now;
            }
            6 => {
                self.down = p[0] & 0x10 != 0;
                let i = (p[1] >> 4).wrapping_sub(1) as usize;
                if i >= 5 { self.bad += 1; return None; }
                let (x, y) = (((p[1] & 15) as i32) << 8 | p[2] as i32, (p[3] as i32) << 8 | p[4] as i32);
                if let (Some((ox, oy)), true) = (self.pos[i], main == Some(i)) { dx = x - ox; dy = oy - y; }
                self.pos[i] = Some((x, y));
            }
            _ => {
                self.down = p[0] & 0x80 != 0;
                for (head, a, b) in [(p[0], p[1], p[2]), (p[3], p[4], p[5])] {
                    let i = ((head >> 4) & 7).wrapping_sub(1) as usize;
                    if i >= 5 { continue; }
                    let (mx, my) = (a as i8 as i32, b as i8 as i32);
                    if let Some(v) = &mut self.pos[i] { v.0 += mx; v.1 += my; }
                    if main == Some(i) { dx = mx; dy = -my; }
                }
            }
        }
        // lompatan mustahil (jari berganti / paket rusak)
        if dx.abs() > 400 || dy.abs() > 400 { self.bad += 1; dx = 0; dy = 0; }
        self.moved += dx.abs() + dy.abs();
        Some(Event { dx, dy, down: self.down, tap })
    }
}

/// Cari ID PnP FocalTech (FLT0101..0103) di DSDT, cara Linux mengenalinya.
pub unsafe fn has_focaltech(rsdp: usize) -> bool {
    use core::ptr::read_unaligned as rd;
    if rsdp == 0 { return false; }
    let x = *((rsdp + 15) as *const u8) >= 2;
    let (root, step) = if x { (rd((rsdp + 24) as *const u64) as usize, 8) } else { (rd((rsdp + 16) as *const u32) as usize, 4) };
    if root == 0 || root >= 1 << 32 { return false; }
    let len = rd((root + 4) as *const u32) as usize;
    for o in (36..len).step_by(step) {
        let t = if x { rd((root + o) as *const u64) as usize } else { rd((root + o) as *const u32) as usize };
        if t >= 1 << 32 || rd(t as *const [u8; 4]) != *b"FACP" { continue; }
        let d = rd((t + 40) as *const u32) as usize;
        if d == 0 || rd(d as *const [u8; 4]) != *b"DSDT" { return false; }
        let aml = core::slice::from_raw_parts(d as *const u8, rd((d + 4) as *const u32) as usize);
        // bentuk string "FLT010x" atau EisaId terkompresi (0x19 0x94 0x01 0x0x)
        return aml.windows(6).any(|w| w == b"FLT010")
            || aml.windows(4).any(|w| w[..3] == [0x19, 0x94, 0x01] && (1..=3).contains(&w[3]));
    }
    false
}
