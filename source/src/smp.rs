//! Starts the other CPU cores and shares row based work with them.
use core::arch::{asm, global_asm};
use core::ptr::{addr_of, read_unaligned, write_volatile};
use core::sync::atomic::{AtomicBool, AtomicUsize, Ordering::SeqCst};

const MAX: usize = 8;
const AT: usize = 0x8000;

global_asm!(r#"
.section .text
.global sally_ap
sally_ap:
    mov eax, cr0
    and eax, 0x9ffffffb
    or eax, 2
    mov cr0, eax
    mov eax, cr4
    or eax, 0x600
    mov cr4, eax
    call ap_main
"#);
extern "C" { fn sally_ap(); }

// Real mode entry at 0x8000: load our GDT, enter protected mode, take a stack, jump.
const CODE: &[u8] = &[
    0xfa, 0x31, 0xc0, 0x8e, 0xd8, 0x66, 0x0f, 0x01, 0x16, 0x10, 0x8f, 0x0f, 0x20, 0xc0, 0x0c, 0x01, 0x0f, 0x22, 0xc0,
    0x66, 0xea, 0x1b, 0x80, 0x00, 0x00, 0x08, 0x00,
    0x66, 0xb8, 0x10, 0x00, 0x8e, 0xd8, 0x8e, 0xc0, 0x8e, 0xd0, 0x8e, 0xe0, 0x8e, 0xe8,
    0x8b, 0x25, 0x00, 0x8f, 0x00, 0x00, 0xff, 0x25, 0x04, 0x8f, 0x00, 0x00,
];

#[repr(C, align(16))]
struct Stack([u8; 16384]);
static mut STACKS: [Stack; MAX - 1] = [const { Stack([0; 16384]) }; MAX - 1];

static CORES: AtomicUsize = AtomicUsize::new(1);
static FOUND: AtomicUsize = AtomicUsize::new(1);
static ENABLED: AtomicBool = AtomicBool::new(true);
static FUNC: AtomicUsize = AtomicUsize::new(0);
static CTX: AtomicUsize = AtomicUsize::new(0);
static PARTS: AtomicUsize = AtomicUsize::new(1);
static SEQ: AtomicUsize = AtomicUsize::new(0);
static DONE: AtomicUsize = AtomicUsize::new(0);

/// Cores running, and cores listed by the firmware.
pub fn cores() -> (usize, usize) { (CORES.load(SeqCst), FOUND.load(SeqCst)) }
pub fn enabled() -> bool { ENABLED.load(SeqCst) }
pub fn set_enabled(on: bool) { ENABLED.store(on, SeqCst) }
pub fn used() -> usize { if enabled() { cores().0 } else { 1 } }

#[no_mangle]
extern "C" fn ap_main() -> ! {
    unsafe {
        crate::video::apply();
        crate::idle::join();
    }
    let part = CORES.fetch_add(1, SeqCst);
    let mut seen = SEQ.load(SeqCst);
    loop {
        let seq = SEQ.load(SeqCst);
        if seq == seen {
            unsafe { asm!("sti", "hlt", "cli") }
            continue;
        }
        seen = seq;
        if part < PARTS.load(SeqCst) {
            let f: fn(usize, usize, usize) = unsafe { core::mem::transmute(FUNC.load(SeqCst)) };
            f(CTX.load(SeqCst), part, PARTS.load(SeqCst));
        }
        DONE.fetch_add(1, SeqCst);
    }
}

fn call<F: Fn(usize, usize)>(ctx: usize, part: usize, parts: usize) {
    unsafe { (*(ctx as *const F))(part, parts) }
}

fn dispatch<F: Fn(usize, usize) + Sync>(parts: usize, f: &F) {
    let cores = cores().0;
    if cores == 1 { return f(0, 1) }
    FUNC.store(call::<F> as fn(usize, usize, usize) as usize, SeqCst);
    CTX.store(f as *const F as usize, SeqCst);
    PARTS.store(parts, SeqCst);
    DONE.store(0, SeqCst);
    SEQ.fetch_add(1, SeqCst);
    unsafe { crate::idle::wake_others() }
    f(0, parts);
    while DONE.load(SeqCst) != cores - 1 { core::hint::spin_loop() }
}

/// Runs `f(part, parts)` split over the cores in use.
pub fn run<F: Fn(usize, usize) + Sync>(f: &F) { dispatch(used(), f) }
/// Runs `f` once on every running core, even when multicore is turned off.
pub fn every<F: Fn(usize, usize) + Sync>(f: &F) { dispatch(cores().0, f) }

/// APIC IDs of the enabled processors, from the ACPI MADT.
unsafe fn processors(rsdt: u32, ids: &mut [u8; MAX]) -> usize {
    let word = |a: u32| unsafe { read_unaligned(a as *const u32) };
    let mut n = 0;
    for k in 0..(word(rsdt + 4).saturating_sub(36) / 4).min(64) {
        let table = word(rsdt + 36 + k * 4);
        if word(table) != u32::from_le_bytes(*b"APIC") { continue }
        let end = table + word(table + 4);
        let mut at = table + 44;
        while at + 2 <= end {
            let e = at as *const u8;
            unsafe {
                let (kind, len) = (*e, *e.add(1) as u32);
                if len < 2 { break }
                if kind == 0 && word(at + 4) & 1 != 0 && n < MAX { ids[n] = *e.add(3); n += 1 }
                at += len;
            }
        }
    }
    n
}

pub unsafe fn start(rsdt: u32) {
    unsafe {
        if rsdt == 0 || !crate::idle::ready() { return }
        let mut ids = [0u8; MAX];
        let n = processors(rsdt, &mut ids);
        FOUND.store(n.max(1), SeqCst);
        let me = crate::idle::id();
        core::ptr::copy_nonoverlapping(CODE.as_ptr(), AT as *mut u8, CODE.len());
        let (limit, base) = crate::idle::gdt();
        write_volatile(0x8f10 as *mut u16, limit);
        core::ptr::write_unaligned(0x8f12 as *mut u32, base);
        write_volatile(0x8f04 as *mut u32, sally_ap as usize as u32);
        let mut slot = 0;
        for &id in &ids[..n] {
            if id == me || slot >= MAX - 1 { continue }
            write_volatile(0x8f00 as *mut u32, addr_of!(STACKS) as u32 + (slot as u32 + 1) * 16384);
            let before = CORES.load(SeqCst);
            crate::idle::ipi(id, 0x4500); // INIT
            crate::ps2::delay_ms(10);
            for _ in 0..2 {
                crate::idle::ipi(id, 0x4600 | (AT as u32 >> 12)); // SIPI
                crate::ps2::delay_ms(2);
                if CORES.load(SeqCst) != before { break }
            }
            let from = crate::ps2::millis();
            while CORES.load(SeqCst) == before && crate::ps2::millis().wrapping_sub(from) < 100 {}
            // Stop here if one fails: a late starter must not share the next stack.
            if CORES.load(SeqCst) == before { crate::idle::ipi(id, 0x4500); break }
            slot += 1;
        }
    }
}
