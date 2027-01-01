#!/usr/bin/env bash
# Butuh: rustup target add x86_64-unknown-none
set -e
cd "$(dirname "$0")"
cargo build --release
mkdir -p hasil-build
cp target/x86_64-unknown-none/release/kernel hasil-build/kernel.elf
cp install.sh hasil-build/
