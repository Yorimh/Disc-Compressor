rm -rf o; mkdir o; CXX=aarch64-linux-gnu-g++; CC=aarch64-linux-gnu-gcc
INC="-Isrc/lib -Isrc/osd -Isrc/lib/util -I3rdparty/zlib -I3rdparty/flac/include -I3rdparty/zstd/lib -I3rdparty -I3rdparty/utf8proc"
F="-O2 -w -ffunction-sections -fdata-sections -DCRLF=2 -DLSB_FIRST -DPTR64=1 -DSDLMAME_UNIX -DSDLMAME_LINUX -DNDEBUG -DFLAC__NO_DLL -DUTF8PROC_STATIC"
U=src/lib/util
for n in avhuff aviio bitmap cdrom chd chdcodec corefile corestr coreutil flac hashing huffman ioprocs ioprocsfilter md5 vecstream palette path strformat unicode vbiparse; do echo "$CXX -std=c++20 $F $INC -c $U/$n.cpp -o o/$n.o"; done > j
for f in src/tools/chdman.cpp src/osd/osdcore.cpp src/osd/osdsync.cpp src/osd/strconv.cpp src/osd/modules/file/posix{file,dir,ptty,socket}.cpp stub.cpp; do [ -f $f ] && echo "$CXX -std=c++20 $F $INC -Isrc/osd/modules/file -Isrc/osd/modules/lib -c $f -o o/$(basename $f .cpp).o"; done >> j
for f in 3rdparty/zlib/{adler32,crc32,deflate,inflate,inftrees,inffast,trees,zutil,compress,uncompr}.c 3rdparty/utf8proc/utf8proc.c; do echo "$CC $F $INC -DZ_HAVE_UNISTD_H -c $f -o o/$(basename $f .c).o"; done >> j
for f in 3rdparty/lzma/C/{Alloc,LzFind,LzmaDec,LzmaEnc,CpuArch}.c; do echo "$CC $F -DZ7_ST -I3rdparty/lzma/C -c $f -o o/$(basename $f .c).o"; done >> j
for f in 3rdparty/flac/src/libFLAC/*.c; do case $f in *ogg*) continue;; esac; echo "$CC $F $INC -I3rdparty/flac/src/libFLAC/include -DHAVE_CONFIG_H=0 -DFLAC__HAS_OGG=0 -DHAVE_LROUND -DHAVE_STDINT_H -DPACKAGE_VERSION='\"1.4\"' -c $f -o o/fl_$(basename $f .c).o"; done >> j
for f in 3rdparty/zstd/lib/{common,compress,decompress}/*.c; do echo "$CC $F $INC -DZSTD_DISABLE_ASM=1 -c $f -o o/zs_$(basename $f .c).o"; done >> j
tr '\n' '\0' < j | xargs -0 -P4 -I{} sh -c '{}' 2>&1 | grep -E 'error' | sort -u | head -8
aarch64-linux-gnu-gcc -O2 -fno-stack-protector -c shim.c -o o/shim.o
$CXX -static -Wl,-e,shim_start -Wl,--gc-sections -s o/*.o -o chdman -lpthread -lutil 2>&1 | grep -oE "undefined reference to .*|cannot.*" | sort -u | head -15
