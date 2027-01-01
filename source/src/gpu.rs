//! Minimal Intel HD Graphics (Sandy/Ivy Bridge) mode-set driver.
//! The firmware already drives the panel at its native timing and upscales a small
//! mode with the panel fitter. We switch the fitter off and scan out a native-size image.
use crate::ps2::{delay_ms, inl, outl};
use core::ptr::{read_volatile, write_volatile};

pub struct Mode { pub fb: u32, pub pitch: u32, pub w: u32, pub h: u32, pub status: &'static str }

fn pci(reg: u32) -> u32 {
    // bus 0, device 2, function 0: where Intel puts its GPU.
    unsafe { outl(0xcf8, 0x8000_0000 | (2 << 11) | reg); inl(0xcfc) }
}

unsafe fn rd(a: u32) -> u32 { unsafe { read_volatile(a as *const u32) } }
unsafe fn wr(a: u32, v: u32) { unsafe { write_volatile(a as *mut u32, v) } }

pub unsafe fn native(old: Mode) -> Mode {
    let fail = |status| Mode { status, ..old };
    let id = pci(0);
    if id & 0xffff != 0x8086 { return fail("firmware (no Intel GPU)") }
    if ![0x0102, 0x0106, 0x010a, 0x0112, 0x0116, 0x0122, 0x0126, 0x0152, 0x0156, 0x015a, 0x0162, 0x0166, 0x016a]
        .contains(&(id >> 16)) { return fail("firmware (unsupported GPU)") }
    if pci(0x14) != 0 || pci(0x1c) != 0 { return fail("firmware (GPU above 4 GB)") }
    let (mmio, aperture) = (pci(0x10) & !0xf, pci(0x18) & !0xf);

    unsafe {
        let Some(pipe) = (0..3).find(|p| rd(mmio + 0x70008 + p * 0x1000) & 0x8000_0000 != 0)
            else { return fail("firmware (no active pipe)") };
        let (timing, plane) = (mmio + 0x60000 + pipe * 0x1000, mmio + 0x70180 + pipe * 0x1000);
        let fitter = mmio + 0x68070 + pipe * 0x800;
        let w = (rd(timing) & 0xfff) + 1;
        let h = (rd(timing + 0x0c) & 0xfff) + 1;
        if w <= old.w && h <= old.h { return fail("firmware (already native)") }
        if !(1024..=1600).contains(&w) || !(600..=900).contains(&h) { return fail("firmware (odd panel size)") }

        let surf = rd(plane + 0x1c) & !0xfff;
        if aperture + surf != old.fb { return fail("firmware (unexpected framebuffer)") }
        let pitch = (w * 4 + 63) & !63;
        // Every page of the larger image must already be mapped in the graphics page table.
        let pages = (surf >> 12)..=((surf + pitch * h - 1) >> 12);
        for page in pages {
            if rd(mmio + 0x20_0000 + page * 4) & 1 == 0 { return fail("firmware (video memory too small)") }
        }

        let ctrl = rd(plane);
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
        Mode { fb: old.fb, pitch, w, h, status: "Intel native mode" }
    }
}
