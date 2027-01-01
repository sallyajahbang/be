ENTRY(_start)
SECTIONS {
  . = 1M;
  .text : { KEEP(*(.multiboot)) *(.text .text.*) }
  .rodata : ALIGN(4K) { *(.rodata .rodata.*) }
  .data : ALIGN(4K) { *(.data .data.*) *(.got*) }
  .bss : ALIGN(4K) { *(COMMON) *(.bss .bss.*) kernel_end = .; }
  /DISCARD/ : { *(.eh_frame*) *(.note*) }
}
