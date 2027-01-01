//! Lets the CPU halt between polls. A local APIC timer wakes it 4000 times a second.
//! If the timer does not arrive at boot, the main loop keeps spinning as before.
use core::arch::{asm, global_asm};
use core::ptr::{addr_of, addr_of_mut, read_volatile, write_volatile};

global_asm!(r#"
.section .bss
.align 4
.global sally_ticks
sally_ticks: .long 0
.global sally_eoi
sally_eoi: .long 0
.section .text
.global sally_tick
sally_tick:
    push eax
    inc dword ptr [sally_ticks]
    mov eax, [sally_eoi]
    mov dword ptr [eax], 0
    pop eax
    iretd
.global sally_ignore
sally_ignore:
    iretd
.global sally_gp
sally_gp:
    push eax
    mov eax, [esp+8]
    cmp byte ptr [eax], 0x0f
    jne sally_fault
    cmp byte ptr [eax+1], 0x30
    je 3f
    cmp byte ptr [eax+1], 0x32
    jne sally_fault
    mov dword ptr [esp], 0
    xor edx, edx
3:  add dword ptr [esp+8], 2
    pop eax
    add esp, 4
    iretd
.global sally_fault
sally_fault:
    cli
1:  hlt
    jmp 1b
"#);

extern "C" {
    static sally_ticks: u32;
    static mut sally_eoi: u32;
    fn sally_tick();
    fn sally_ignore();
    fn sally_fault();
    fn sally_gp();
}

static GDT: [u64; 3] = [0, 0x00cf_9a00_0000_ffff, 0x00cf_9200_0000_ffff];
static mut IDT: [u64; 256] = [0; 256];
static mut READY: bool = false;
static mut LOADED: bool = false;
static mut BASE: u32 = 0;

/// True once the exception handlers are in place.
pub fn ready_gdt() -> bool { unsafe { LOADED } }
pub fn ready() -> bool { unsafe { READY } }
pub fn gdt() -> (u16, u32) { (23, GDT.as_ptr() as u32) }
unsafe fn lapic(r: u32, v: u32) { unsafe { write_volatile((BASE + r) as *mut u32, v) } }
pub unsafe fn id() -> u8 { unsafe { (read_volatile((BASE + 0x20) as *const u32) >> 24) as u8 } }
pub unsafe fn ipi(to: u8, command: u32) {
    unsafe {
        lapic(0x310, (to as u32) << 24);
        lapic(0x300, command);
        while read_volatile((BASE + 0x300) as *const u32) & 0x1000 != 0 {}
    }
}
/// Interrupt 0x41 on every other core.
pub unsafe fn wake_others() { unsafe { lapic(0x300, 0x000c_4041) } }
unsafe fn load_idt() {
    let idtr = Table { limit: 2047, base: addr_of!(IDT) as u32 };
    unsafe { asm!("lidt [{i}]", i = in(reg) &idtr) }
}
/// Interrupt setup for a secondary core, which already runs on our GDT.
pub unsafe fn join() {
    unsafe { load_idt(); lapic(0xf0, 0x1ff) }
}

#[repr(C, packed)]
struct Table { limit: u16, base: u32 }

fn gate(f: unsafe extern "C" fn()) -> u64 {
    let a = f as usize as u64;
    (a & 0xffff) | (0x08 << 16) | (0x8e00u64 << 32) | ((a >> 16) << 48)
}

pub unsafe fn init() -> bool {
    unsafe {
        let c = core::arch::x86::__cpuid(1);
        if c.edx & (1 << 9) == 0 || c.edx & (1 << 5) == 0 { return false }
        let (lo, _hi): (u32, u32);
        asm!("rdmsr", in("ecx") 0x1bu32, out("eax") lo, out("edx") _hi);
        // Must be enabled and not in x2APIC mode.
        if lo & 0x800 == 0 || lo & 0x400 != 0 { return false }
        let base = lo & 0xffff_f000;
        let wr = |r: u32, v: u32| write_volatile((base + r) as *mut u32, v);

        let gdt = Table { limit: 23, base: GDT.as_ptr() as u32 };
        asm!("lgdt [{g}]", "push 0x08", "lea {t}, [2f]", "push {t}", "retf", "2:",
             "mov {t:e}, 0x10", "mov ds, {t:x}", "mov es, {t:x}", "mov ss, {t:x}", "mov fs, {t:x}", "mov gs, {t:x}",
             g = in(reg) &gdt, t = out(reg) _);
        let idt = &mut *addr_of_mut!(IDT);
        for (i, e) in idt.iter_mut().enumerate() {
            *e = gate(if i == 13 { sally_gp } else if i < 32 && i != 2 { sally_fault } else if i == 0x40 || i == 0x41 { sally_tick } else { sally_ignore });
        }
        load_idt();
        LOADED = true;
        BASE = base;

        // No legacy interrupts: keyboard and mouse stay polled.
        crate::ps2::outb(0x21, 0xff);
        crate::ps2::outb(0xa1, 0xff);
        write_volatile(addr_of_mut!(sally_eoi), base + 0xb0);
        wr(0xf0, 0x1ff);
        for lvt in [0x330, 0x340, 0x350, 0x370] { wr(lvt, 0x1_0000) }
        wr(0x3e0, 0x3); // divide by 16
        wr(0x320, 0x1_0000);
        wr(0x380, u32::MAX);
        crate::ps2::delay_ms(10);
        let per_ms = (u32::MAX - read_volatile((base + 0x390) as *const u32)) / 10;
        if per_ms < 4 { return false }
        wr(0x320, 0x2_0000 | 0x40); // periodic
        wr(0x380, per_ms / 4);
        asm!("sti");
        crate::ps2::delay_ms(5);
        asm!("cli");
        READY = read_volatile(addr_of!(sally_ticks)) > 2;
        if !READY { wr(0x320, 0x1_0000) }
        READY
    }
}

pub fn wait() {
    unsafe {
        if READY { asm!("sti", "hlt", "cli") } else { core::hint::spin_loop() }
    }
}
