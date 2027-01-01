//! Hardware identification for the Task Manager.
use crate::ps2::{inl, outl};

#[derive(Clone, Copy)]
pub struct Info {
    pub cpu: [u8; 48],
    pub threads: u32,
    /// PCI vendor and device ID of the display controller, 0 if none was found.
    pub gpu: (u32, u32),
    pub ram_mb: u32,
    /// Kernel code, data and buffers.
    pub kernel_kb: u32,
}

impl Info {
    pub const EMPTY: Info = Info { cpu: [0; 48], threads: 1, gpu: (0, 0), ram_mb: 0, kernel_kb: 0 };

    pub fn cpu_name(&self) -> &[u8] {
        let end = self.cpu.iter().position(|&c| c == 0).unwrap_or(48);
        let s = &self.cpu[..end];
        let start = s.iter().position(|&c| c != b' ').unwrap_or(0);
        if s.is_empty() { b"x86 processor" } else { &s[start..] }
    }

    pub fn gpu_vendor(&self) -> &'static [u8] {
        match self.gpu.0 {
            0x8086 => b"Intel",
            0x1002 | 0x1022 => b"AMD",
            0x10de => b"NVIDIA",
            0x1234 => b"QEMU / Bochs",
            0x15ad => b"VMware",
            0x80ee => b"VirtualBox",
            0 => b"Unknown",
            _ => b"Other",
        }
    }

    pub fn detect() -> Info {
        use core::arch::x86::__cpuid;
        let mut info = Info::EMPTY;
        #[allow(unused_unsafe)]
        unsafe {
            info.threads = ((__cpuid(1).ebx >> 16) & 0xff).max(1);
            if __cpuid(0x8000_0000).eax >= 0x8000_0004 {
                for leaf in 0..3 {
                    let r = __cpuid(0x8000_0002 + leaf);
                    for (k, v) in [r.eax, r.ebx, r.ecx, r.edx].iter().enumerate() {
                        let at = leaf as usize * 16 + k * 4;
                        info.cpu[at..at + 4].copy_from_slice(&v.to_le_bytes());
                    }
                }
            }
        }
        // First display controller (PCI class 3).
        'scan: for bus in 0..8u32 {
            for dev in 0..32u32 {
                let address = 0x8000_0000 | (bus << 16) | (dev << 11);
                let read = |reg: u32| unsafe { outl(0xcf8, address | reg); inl(0xcfc) };
                let id = read(0);
                if id & 0xffff != 0xffff && read(8) >> 24 == 3 {
                    info.gpu = (id & 0xffff, id >> 16);
                    break 'scan;
                }
            }
        }
        info
    }
}
