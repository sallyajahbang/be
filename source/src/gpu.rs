//! Display driver for Intel HD Graphics (Sandy/Ivy Bridge), as in the ASUS X200CA.
//! It scans out at the panel's native size and flips between two buffers on the
//! vertical blank (vsync). There is no 3D or video acceleration.
//!
//! The firmware already drives the panel at its native timing, so only the display
//! plane and the panel fitter are touched.
use crate::ps2::{delay_ms, inl, millis, outl};
use core::ptr::{read_volatile, write_volatile};

/// Page flipping between two buffers. The hardware latches a new address at vblank.
pub struct Flip {
    /// DSPSURF: the address to show from the next vblank.
    pub surf_reg: *mut u32,
    /// DSPSURFLIVE: the address being scanned out now.
    pub live_reg: *const u32,
    pub surf: [u32; 2],
    /// The same two buffers as the CPU sees them.
    pub buf: [*mut u8; 2],
    pub shown: usize,
    pub pending: bool,
    pub since: u32,
}

impl Flip {
    pub fn show(&mut self, n: usize) {
        unsafe { write_volatile(self.surf_reg, self.surf[n]) }
        self.shown = n;
        self.pending = true;
        self.since = millis();
    }

    /// True once the last flip has happened.
    pub fn done(&mut self) -> bool {
        if self.pending && unsafe { read_volatile(self.live_reg) } & !0xfff == self.surf[self.shown] { self.pending = false }
        !self.pending
    }

    fn wait(&mut self) -> bool {
        while !self.done() {
            if millis().wrapping_sub(self.since) > 100 { return false }
        }
        true
    }
}

pub struct Mode { pub fb: u32, pub pitch: u32, pub w: u32, pub h: u32, pub status: &'static str, pub vsync: &'static str, pub flip: Option<Flip> }

/// Size of the second buffer in system memory, for when the firmware mapped too
/// little video memory. The caller finds free RAM for it.
pub const SPARE: u32 = 5504 * 768;
pub const SPARE_AT: u32 = 64 << 20;

fn pci(reg: u32) -> u32 {
    // bus 0, device 2, function 0: where Intel puts its GPU.
    unsafe { outl(0xcf8, 0x8000_0000 | (2 << 11) | reg); inl(0xcfc) }
}

unsafe fn rd(a: u32) -> u32 { unsafe { read_volatile(a as usize as *const u32) } }
unsafe fn wr(a: u32, v: u32) { unsafe { write_volatile(a as usize as *mut u32, v) } }

/// The graphics page table: one entry per 4 KB page of video address space.
fn gtt(mmio: u32, page: u32) -> u32 { mmio + 0x20_0000 + page * 4 }

/// Whether `len` bytes from `surf` are backed by present, consecutive pages.
unsafe fn mapped(mmio: u32, surf: u32, len: u32) -> bool {
    let (first, last) = (surf >> 12, (surf + len - 1) >> 12);
    unsafe {
        let base = rd(gtt(mmio, first));
        // Consecutive addresses rule out entries that all point at one scratch page.
        base & 1 != 0 && (first..=last).all(|p| rd(gtt(mmio, p)) == base.wrapping_add((p - first) << 12))
    }
}

/// Sets up the second buffer and checks that flipping really works.
unsafe fn flipping(mmio: u32, aperture: u32, plane: u32, surf: u32, len: u32, spare: bool) -> Result<Flip, &'static str> {
    let second = (surf + len + 0x3ffff) & !0x3ffff;
    // Stay inside the smallest aperture these chips have.
    if second + len > 128 << 20 { return Err("off: no room for a second buffer") }
    unsafe {
        if !mapped(mmio, second, len) {
            if !spare || len > SPARE { return Err("off: video memory too small") }
            // Point the unused part of the page table at our own memory (uncached).
            for k in 0..len.div_ceil(4096) { wr(gtt(mmio, (second >> 12) + k), (SPARE_AT + k * 4096) | 0b011) }
            let _ = rd(gtt(mmio, second >> 12));
            wr(mmio + 0x10_1008, 1); // flush the GPU's address cache
            core::arch::asm!("wbinvd");
        }
        core::ptr::write_bytes((aperture + second) as usize as *mut u8, 0, len as usize);
        let mut flip = Flip {
            surf_reg: (plane + 0x1c) as usize as *mut u32,
            live_reg: (plane + 0x2c) as usize as *const u32,
            surf: [surf, second],
            buf: [(aperture + surf) as usize as *mut u8, (aperture + second) as usize as *mut u8],
            shown: 0, pending: false, since: 0,
        };
        wr(plane, rd(plane) & !(1 << 9)); // flips wait for vblank
        for n in [1, 0] {
            flip.show(n);
            if !flip.wait() {
                wr(plane + 0x1c, surf);
                return Err("off: flip test failed");
            }
        }
        Ok(flip)
    }
}

pub unsafe fn native(old: Mode, spare: bool) -> Mode {
    let fail = |old: Mode, status| Mode { status, ..old };
    let id = pci(0);
    if id & 0xffff != 0x8086 { return fail(old, "firmware (no Intel GPU)") }
    if ![0x0102, 0x0106, 0x010a, 0x0112, 0x0116, 0x0122, 0x0126, 0x0152, 0x0156, 0x015a, 0x0162, 0x0166, 0x016a]
        .contains(&(id >> 16)) { return fail(old, "firmware (unsupported GPU)") }
    if pci(0x14) != 0 || pci(0x1c) != 0 { return fail(old, "firmware (GPU above 4 GB)") }
    let (mmio, aperture) = (pci(0x10) & !0xf, pci(0x18) & !0xf);

    unsafe {
        let Some(pipe) = (0..3).find(|p| rd(mmio + 0x70008 + p * 0x1000) & 0x8000_0000 != 0)
            else { return fail(old, "firmware (no active pipe)") };
        let (timing, plane) = (mmio + 0x60000 + pipe * 0x1000, mmio + 0x70180 + pipe * 0x1000);
        let fitter = mmio + 0x68070 + pipe * 0x800;
        let w = (rd(timing) & 0xfff) + 1;
        let h = (rd(timing + 0x0c) & 0xfff) + 1;
        if !(1024..=1600).contains(&w) || !(600..=900).contains(&h) { return fail(old, "firmware (odd panel size)") }

        crate::blt::attach(mmio, id >> 16);
        crate::overlay::attach(mmio, id >> 16, pipe, w, h);
        let surf = rd(plane + 0x1c) & !0xfff;
        if aperture + surf != old.fb { return fail(old, "firmware (unexpected framebuffer)") }
        let ctrl = rd(plane);
        // The firmware may already run the panel natively (usual with UEFI).
        let already = w == old.w && h == old.h && (ctrl >> 26) & 0xf == 0x6 && ctrl & (1 << 10) == 0 && rd(plane + 0x08) == old.pitch;
        let (pitch, status) = if already {
            (old.pitch, "Intel native mode")
        } else {
            if w <= old.w && h <= old.h { return fail(old, "firmware (unknown format)") }
            let pitch = (w * 4 + 63) & !63;
            // Every page of the larger image must already be mapped in the graphics page table.
            for page in (surf >> 12)..=((surf + pitch * h - 1) >> 12) {
                if rd(gtt(mmio, page)) & 1 == 0 { return fail(old, "firmware (video memory too small)") }
            }
            wr(plane, ctrl & !0x8000_0000); // plane off
            wr(plane + 0x1c, surf);
            delay_ms(40);
            wr(timing + 0x1c, ((w - 1) << 16) | (h - 1)); // PIPESRC
            wr(fitter + 0x10, 0); // PF_CTL off
            wr(fitter, 0); // PF_WIN_POS
            wr(fitter + 4, 0); // PF_WIN_SZ (latches)
            wr(plane + 0x08, pitch);
            wr(plane + 0x04, 0); // linear offset
            wr(plane + 0x24, 0); // tile offset
            // Linear, 32 bpp BGRX.
            wr(plane, (ctrl & !((0xf << 26) | (1 << 10))) | (0x6 << 26) | 0x8000_0000);
            wr(plane + 0x1c, surf);
            delay_ms(40);
            (pitch, "Intel native mode")
        };
        crate::blt::set_screen(surf);
        let (flip, vsync) = match flipping(mmio, aperture, plane, surf, pitch * h, spare) {
            Ok(f) => (Some(f), "on (page flip)"),
            Err(why) => (None, why),
        };
        Mode { fb: old.fb, pitch, w, h, status, vsync, flip }
    }
}
