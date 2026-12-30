#!/bin/sh
# Ubuntu 24.04: apt install g++-aarch64-linux-gnu git python3
set -e
cd "$(dirname "$0")"
git clone --depth 1 --branch mame0289 https://github.com/mamedev/mame mame-src
cp chdman/* mame-src/
(cd mame-src && bash build.sh && python3 patch.py)
mkdir -p lib && cp mame-src/chdman lib/libchdman.so
