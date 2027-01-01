#!/bin/sh
# Needs Rust nightly + the rust-src component
set -e
cargo build --release --target i686-unknown-linux-gnu \
  -Zbuild-std=core,compiler_builtins -Zbuild-std-features=compiler-builtins-mem
cp target/i686-unknown-linux-gnu/release/sallyos sallyos.bin
