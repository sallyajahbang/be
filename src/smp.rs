//! Multicore: ACPI MADT + INIT-SIPI. Core tambahan dipakai menyalin frame.
use core::arch::{asm, global_asm, x86_64::__cpuid};
use core::ptr::{read_unaligned as rd, write_volatile};
use core::sync::atomic::{AtomicU32, AtomicU64, AtomicUsize, Ordering::SeqCst};

global_asm!(r#"
.section .text
.global tramp
.global tramp_end
.code16
tramp:
  cli
  xor ax, ax
  mov ds, ax
  .byte 0x0f, 0x01, 0x16
  .word 0x8000 + (tgdtr - tramp)
  mov eax, cr0
  or al, 1
  mov cr0, eax
  .byte 0x66, 0xea
  .long 0x8000 + (t32 - tramp)
  .word 8
.code32
t32:
  mov ax, 16
  mov ds, ax
  mov es, ax
  mov ss, ax
  mov eax, cr4
  or eax, 0x620
  mov cr4, eax
  mov eax, offset p4
  mov cr3, eax
  mov ecx, 0xC0000080
  rdmsr
  or eax, 0x100
  wrmsr
  mov eax, cr0
  and eax, 0x9ffffffb
  or eax, 0x80000002
  mov cr0, eax
  .byte 0xea
  .long 0x8000 + (t64 - tramp)
  .word 24
.code64
t64:
  mov rsp, qword ptr [0x7000]
  movabs rax, offset ap_main
  call rax
.balign 8
tgdt: .quad 0, 0x00cf9a000000ffff, 0x00cf92000000ffff, 0x00af9a000000ffff
tgdtr: .word 31
  .long 0x8000 + (tgdt - tramp)
tramp_end:
"#);

pub const MAX: usize = 8;
pub struct Core { pub apic: AtomicU32, pub busy: AtomicU64, pub jobs: AtomicU64 }
const C: Core = Core { apic: AtomicU32::new(0), busy: AtomicU64::new(0), jobs: AtomicU64::new(0) };
pub static CORES: [Core; MAX] = [C; MAX];
pub static ONLINE: AtomicUsize = AtomicUsize::new(1);
static GEN: AtomicUsize = AtomicUsize::new(0);
static DONE: AtomicUsize = AtomicUsize::new(0);
static JOB: [AtomicUsize; 6] = [AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0)];
static mut STACKS: [[u128; 1024]; MAX] = [[0; 1024]; MAX];

pub fn tsc() -> u64 { unsafe { core::arch::x86_64::_rdtsc() } }

fn band(i: usize) {
    let [src, dst, pitch, w, h, bytes] = [0, 1, 2, 3, 4, 5].map(|k| JOB[k].load(SeqCst));
    let n = ONLINE.load(SeqCst);
    let t = tsc();
    for y in h * i / n..h * (i + 1) / n {
        if bytes == 4 {
            unsafe { asm!("rep movsd", inout("rcx") w => _, inout("rsi") src + y * w * 4 => _, inout("rdi") dst + y * pitch => _) }
        } else {
            for x in 0..w { unsafe { core::ptr::copy_nonoverlapping((src + (y * w + x) * 4) as *const u8, (dst + y * pitch + x * 3) as *mut u8, 3) } }
        }
    }
    CORES[i].busy.fetch_add(tsc() - t, SeqCst);
    CORES[i].jobs.fetch_add(1, SeqCst);
}
pub fn copy(src: usize, dst: usize, pitch: usize, w: usize, h: usize, bytes: usize) {
    for (k, v) in [src, dst, pitch, w, h, bytes].into_iter().enumerate() { JOB[k].store(v, SeqCst); }
    DONE.store(0, SeqCst);
    GEN.fetch_add(1, SeqCst);
    band(0);
    while DONE.load(SeqCst) < ONLINE.load(SeqCst) - 1 { core::hint::spin_loop() }
}

#[no_mangle]
extern "C" fn ap_main() -> ! {
    unsafe { crate::idt::load() }
    crate::set_pat();
    let i = ONLINE.load(SeqCst);
    CORES[i].apic.store(unsafe { __cpuid(1) }.ebx >> 24, SeqCst);
    let mwait = unsafe { __cpuid(1) }.ecx & 8 != 0;
    let mut last = GEN.load(SeqCst);
    ONLINE.store(i + 1, SeqCst);
    loop {
        while GEN.load(SeqCst) == last {
            if mwait {
                unsafe { asm!("monitor", in("rax") GEN.as_ptr(), in("ecx") 0, in("edx") 0) }
                if GEN.load(SeqCst) == last { unsafe { asm!("mwait", in("eax") 0, in("ecx") 0) } }
            } else { core::hint::spin_loop() }
        }
        last = GEN.load(SeqCst);
        band(i);
        DONE.fetch_add(1, SeqCst);
    }
}

fn wait(cycles: u64) { let t = tsc(); while tsc() - t < cycles { core::hint::spin_loop() } }

/// rsdp = alamat salinan RSDP dari GRUB, khz = frekuensi TSC
pub unsafe fn start(rsdp: usize, khz: u64) {
    extern "C" { static tramp: u8; static tramp_end: u8; }
    let me = __cpuid(1).ebx >> 24;
    CORES[0].apic.store(me, SeqCst);
    if rsdp == 0 { return; }
    let x = *((rsdp + 15) as *const u8) >= 2;
    let (root, step) = if x { (rd((rsdp + 24) as *const u64) as usize, 8) } else { (rd((rsdp + 16) as *const u32) as usize, 4) };
    if root == 0 || root >= 1 << 32 { return; }
    let len = rd((root + 4) as *const u32) as usize;
    let madt = (36..len).step_by(step).map(|o| if x { rd((root + o) as *const u64) as usize } else { rd((root + o) as *const u32) as usize })
        .find(|&t| t < 1 << 32 && rd(t as *const [u8; 4]) == *b"APIC");
    let Some(m) = madt else { return };
    let src = core::ptr::addr_of!(tramp);
    let size = core::ptr::addr_of!(tramp_end) as usize - src as usize;
    core::ptr::copy_nonoverlapping(src, 0x8000 as *mut u8, size);
    let icr = |id: u32, v: u32| {
        write_volatile(0xfee0_0310 as *mut u32, id << 24);
        write_volatile(0xfee0_0300 as *mut u32, v);
    };
    let (mut o, end) = (44, rd((m + 4) as *const u32) as usize);
    while o + 2 <= end {
        let [ty, l] = rd((m + o) as *const [u8; 2]);
        if ty == 0 && rd((m + o + 4) as *const u32) & 1 != 0 {
            let id = *((m + o + 3) as *const u8) as u32;
            let n = ONLINE.load(SeqCst);
            if id != me && n < MAX {
                write_volatile(0x7000 as *mut u64, core::ptr::addr_of_mut!(STACKS[n]) as u64 + 16384);
                icr(id, 0x4500); wait(khz * 10);
                for _ in 0..2 {
                    icr(id, 0x4608); wait(khz);
                    if ONLINE.load(SeqCst) > n { break; }
                }
                wait(khz * 20);
            }
        }
        if l == 0 { break; }
        o += l as usize;
    }
}
