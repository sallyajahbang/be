//! Maps the framebuffer as write-combining (PAT), which makes pixel writes much faster.
//! Everything else stays identity mapped with the firmware's cache types.
use core::arch::asm;
use core::ptr::addr_of_mut;

#[repr(align(4096))]
struct Dir([u32; 1024]);
static mut DIR: Dir = Dir([0; 1024]);

pub unsafe fn write_combine(fb: u32, len: u32) {
    unsafe {
        // CPUID.1 EDX: bit 3 = 4 MB pages, bit 16 = PAT.
        let features = core::arch::x86::__cpuid(1).edx;
        if features & (1 << 3) == 0 || features & (1 << 16) == 0 { return }

        let dir = &mut *addr_of_mut!(DIR);
        let (first, last) = (fb >> 22, (fb + len - 1) >> 22);
        for (i, e) in dir.0.iter_mut().enumerate() {
            // present | writable | 4 MB page; PWT selects PAT entry 1.
            let wc = i as u32 >= first && i as u32 <= last;
            *e = ((i as u32) << 22) | 0x83 | if wc { 0x08 } else { 0 };
        }
        USED = true;
        apply();
    }
}

static mut USED: bool = false;

/// Turns the mapping on for the calling core.
pub unsafe fn apply() {
    unsafe {
        if !USED { return }
        // Set PAT entry 1 to write-combining (01).
        let (lo, hi): (u32, u32);
        asm!("rdmsr", in("ecx") 0x277u32, out("eax") lo, out("edx") hi);
        asm!("wbinvd");
        asm!("wrmsr", in("ecx") 0x277u32, in("eax") (lo & !0xff00) | 0x0100, in("edx") hi);
        asm!("mov {t}, cr4", "or {t}, 0x10", "mov cr4, {t}", t = out(reg) _);
        asm!("mov cr3, {d}", d = in(reg) addr_of_mut!(DIR));
        asm!("mov {t}, cr0", "or {t}, 0x80000000", "mov cr0, {t}", t = out(reg) _);
    }
}
