//! CPU power modes for Intel Sandy Bridge to Haswell, set through MSRs.
//! Thermal protection stays with the hardware.
use core::arch::{asm, x86::__cpuid};
use core::sync::atomic::{AtomicU8, Ordering};

pub const MAX: u8 = 0;
pub const BALANCED: u8 = 1;
pub const SAVER: u8 = 2;
static MODE: AtomicU8 = AtomicU8::new(MAX);

pub fn mode() -> u8 { MODE.load(Ordering::Relaxed) }

/// False in virtual machines and on other CPUs, where these registers may fault.
pub fn supported() -> bool {
    #[allow(unused_unsafe)]
    unsafe {
        let v = __cpuid(0);
        let c = __cpuid(1);
        let model = ((c.eax >> 4) & 0xf) | ((c.eax >> 12) & 0xf0);
        crate::idle::ready_gdt() && v.ebx == 0x756e_6547 && (c.eax >> 8) & 0xf == 6 && c.ecx & (1 << 31) == 0 && c.ecx & (1 << 7) != 0
            && [0x2a, 0x2d, 0x3a, 0x3e, 0x3c, 0x45, 0x46].contains(&model)
    }
}

unsafe fn rdmsr(r: u32) -> u64 {
    let (lo, hi): (u32, u32);
    unsafe { asm!("rdmsr", in("ecx") r, out("eax") lo, out("edx") hi) }
    (hi as u64) << 32 | lo as u64
}
unsafe fn wrmsr(r: u32, v: u64) {
    unsafe { asm!("wrmsr", in("ecx") r, in("eax") v as u32, in("edx") (v >> 32) as u32) }
}

pub fn set(mode: u8) {
    MODE.store(mode, Ordering::Relaxed);
    crate::blt::frequency(mode);
    if !supported() { return }
    unsafe {
        #[allow(unused_unsafe)]
        let leaf6 = __cpuid(6);
        let info = rdmsr(0xce);
        let (base, min) = ((info >> 8) & 0xff, (info >> 40) & 0xff);
        // Turbo only exists on some models; without it the base ratio is the top.
        let turbo = if leaf6.eax & 2 != 0 { rdmsr(0x1ad) & 0xff } else { 0 };
        let ratio = match mode { MAX => turbo.max(base), BALANCED => base, _ => min };
        let bias = match mode { MAX => 0, BALANCED => 6, _ => 15 };
        let has_bias = leaf6.ecx & (1 << 3) != 0;
        // Each core has its own request, and the highest one wins.
        crate::smp::every(&|_, _| {
            if ratio != 0 { wrmsr(0x199, ratio << 8) }
            if has_bias { wrmsr(0x1b0, bias) }
        });
    }
}

/// (MHz averaged since the last call, degrees C). Zero means unknown.
pub fn sensors() -> (u32, u32) {
    if !supported() { return (0, 0) }
    unsafe {
        #[allow(unused_unsafe)]
        let leaf6 = __cpuid(6);
        let mut mhz = 0;
        if leaf6.ecx & 1 != 0 {
            let (m, a) = (rdmsr(0xe7), rdmsr(0xe8));
            wrmsr(0xe7, 0);
            wrmsr(0xe8, 0);
            let base = ((rdmsr(0xce) >> 8) & 0xff) as u32 * 100;
            let (m, a) = ((m >> 16) as u32, (a >> 16) as u32);
            if m > 0 { mhz = (base as f32 * a as f32 / m as f32) as u32 }
        }
        let mut temp = 0;
        if leaf6.eax & 1 != 0 {
            let t = rdmsr(0x19c) as u32;
            if t & (1 << 31) != 0 { temp = ((rdmsr(0x1a2) as u32 >> 16) & 0xff).saturating_sub((t >> 16) & 0x7f) }
        }
        (mhz, temp)
    }
}
