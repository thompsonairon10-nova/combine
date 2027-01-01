#!/bin/sh
set -eu
cd "$(dirname "$0")"
out=${1:?absolute path to output library required}
case "$out" in /*) ;; *) exit 2;; esac
rustc --edition 2021 --target aarch64-linux-android --crate-type cdylib \
 -C lto=fat -C opt-level=s -C panic=abort -C linker=rust-lld -C linker-flavor=ld.lld \
 -C link-arg=-z -C link-arg=max-page-size=16384 -C link-arg=--no-undefined \
 recovery.rs -o "$out"
