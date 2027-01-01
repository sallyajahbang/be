//! Driver Intel HD Audio (immediate command), nada tes 48 kHz 16-bit stereo.
use core::ptr::{addr_of, addr_of_mut, read_volatile, write_volatile};

#[repr(C, align(128))]
struct Dma { bdl: [[u64; 2]; 2], pcm: [i16; 19200] }
static mut DMA: Dma = Dma { bdl: [[0; 2]; 2], pcm: [0; 19200] };

pub struct Hda { base: usize, stream: usize, pub codec: u32 }

impl Hda {
    fn r<T>(&self, o: usize) -> T { unsafe { read_volatile((self.base + o) as *const T) } }
    fn w<T>(&self, o: usize, v: T) { unsafe { write_volatile((self.base + o) as *mut T, v) } }
    fn wait(&self, f: impl Fn() -> bool) { for _ in 0..1_000_000 { if f() { return; } core::hint::spin_loop() } }
    fn cmd(&self, c: u32) -> u32 {
        self.wait(|| self.r::<u16>(0x68) & 1 == 0);
        self.w::<u16>(0x68, 2);
        self.w::<u32>(0x60, c);
        self.w::<u16>(0x68, 1);
        self.wait(|| self.r::<u16>(0x68) & 3 == 2);
        self.r(0x64)
    }

    pub fn init(base: usize) -> Option<Hda> {
        let mut h = Hda { base, stream: 0, codec: 0 };
        h.w::<u32>(0x08, 0);
        h.wait(|| h.r::<u32>(0x08) & 1 == 0);
        h.w::<u32>(0x08, 1);
        h.wait(|| h.r::<u32>(0x08) & 1 == 1);
        h.wait(|| h.r::<u16>(0x0e) != 0);
        h.stream = 0x80 + ((h.r::<u16>(0) >> 8 & 15) as usize) * 0x20;
        let codecs = h.r::<u16>(0x0e);
        let mut found = 0;
        for c in 0..4u32 {
            if codecs & (1 << c) == 0 { continue; }
            let v = |n: u32, verb: u32, p: u32| h.cmd(c << 28 | n << 20 | verb << 8 | p);
            let sub = |n: u32| { let s = v(n, 0xf00, 4); (s >> 16 & 255)..(s >> 16 & 255) + (s & 255) };
            for fg in sub(0) {
                if v(fg, 0xf00, 5) & 255 != 1 { continue; }
                found = v(0, 0xf00, 0);
                v(fg, 0x705, 0);
                for n in sub(fg) {
                    let cap = v(n, 0xf00, 9);
                    v(n, 0x705, 0);
                    // gain 0 dB dari kapabilitas amp (widget, atau default function group)
                    let gain = |p: u32| { let a = v(n, 0xf00, p); (if a == 0 { v(fg, 0xf00, p) } else { a }) & 0x7f };
                    if cap & 4 != 0 { h.cmd(c << 28 | n << 20 | 3 << 16 | 0xb000 | gain(0x12)); }
                    if cap & 2 != 0 { let g = gain(0x0d); for i in 0..4 { h.cmd(c << 28 | n << 20 | 3 << 16 | 0x7000 | i << 8 | g); } }
                    match cap >> 20 & 15 {
                        0 => { v(n, 0x706, 0x10); h.cmd(c << 28 | n << 20 | 2 << 16 | 0x0011); }
                        4 => {
                            let pc = v(n, 0xf00, 0x0c);
                            if pc & 16 != 0 { v(n, 0x707, if pc & 8 != 0 { 0xc0 } else { 0x40 }); }
                            if pc & 1 << 16 != 0 { v(n, 0x70c, 2); }
                        }
                        _ => {}
                    }
                }
            }
        }
        h.codec = found;
        if found == 0 { None } else { Some(h) }
    }

    pub fn play(&self, amp: i16) {
        self.stop();
        unsafe {
            let d = &mut *addr_of_mut!(DMA);
            for (i, s) in d.pcm.iter_mut().enumerate() { *s = if (i / 2) % 100 < 50 { amp } else { -amp }; } // 480 Hz
            let p = addr_of!(DMA.pcm) as u64;
            d.bdl = [[p, 19200], [p + 19200, 19200]];
        }
        let s = self.stream;
        self.w::<u8>(s, 1); self.wait(|| self.r::<u8>(s) & 1 == 1);
        self.w::<u8>(s, 0); self.wait(|| self.r::<u8>(s) & 1 == 0);
        let bdl = unsafe { addr_of!(DMA.bdl) } as u64;
        self.w::<u32>(s + 0x18, bdl as u32);
        self.w::<u32>(s + 0x1c, (bdl >> 32) as u32);
        self.w::<u32>(s + 8, 38400);
        self.w::<u16>(s + 0x0c, 1);
        self.w::<u16>(s + 0x12, 0x0011);
        self.w::<u8>(s + 2, 0x10);
        self.w::<u8>(s, 2);
    }
    pub fn stop(&self) { self.w::<u8>(self.stream, 0); }
}
