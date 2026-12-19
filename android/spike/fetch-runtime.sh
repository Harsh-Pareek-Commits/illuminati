#!/bin/bash
# Runs in CI (Ubuntu, with Docker). Puts into the app:
#   - proot, its loader and libtalloc (arm64, from Termux's package repo) as native libs
#   - a Debian arm64 base filesystem as an asset
# Prints every file's hash and proot's library needs, so each build is traceable.
set -euo pipefail
cd "$(dirname "$0")"
JNI=app/src/main/jniLibs/arm64-v8a
ASSETS=app/src/main/assets
REPO=https://packages.termux.dev/apt/termux-main
DEBIAN_IMAGE=debian:bookworm-slim
mkdir -p "$JNI" "$ASSETS" build-tmp
cd build-tmp

echo "== Termux package index"
curl -fsSL "$REPO/dists/stable/main/binary-aarch64/Packages" -o Packages
deb_path() { awk -v p="$1" '$1=="Package:"{cur=$2} cur==p && $1=="Filename:"{print $2; exit}' Packages; }
for pkg in proot libtalloc libandroid-shmem; do
  path=$(deb_path "$pkg")
  [ -n "$path" ] || { echo "package $pkg not found in index"; exit 1; }
  echo "$pkg -> $path"
  curl -fsSL "$REPO/$path" -o "$pkg.deb"
  dpkg-deb -x "$pkg.deb" "x-$pkg"
done

PREFIX_PROOT=x-proot/data/data/com.termux/files/usr
PREFIX_TALLOC=x-libtalloc/data/data/com.termux/files/usr
TALLOC=$(ls "$PREFIX_TALLOC"/lib/libtalloc.so.2* | grep -v '\.so\.2$' | head -1 || true)
[ -n "$TALLOC" ] || TALLOC="$PREFIX_TALLOC/lib/libtalloc.so.2"

cp "$PREFIX_PROOT/bin/proot" proot
cp "$PREFIX_PROOT/libexec/proot/loader" loader
cp -L "$TALLOC" libtalloc.so
cp -L x-libandroid-shmem/data/data/com.termux/files/usr/lib/libandroid-shmem.so libandroid-shmem.so

echo "== proot needs (before patch)"
readelf -d proot | grep -E 'NEEDED|RUNPATH|RPATH' || true
patchelf --replace-needed libtalloc.so.2 libtalloc.so proot
patchelf --remove-rpath proot
patchelf --set-soname libtalloc.so libtalloc.so
patchelf --remove-rpath libtalloc.so
patchelf --remove-rpath libandroid-shmem.so
echo "== proot needs (after patch)"
readelf -d proot | grep -E 'NEEDED|RUNPATH|RPATH' || true
readelf -d libtalloc.so | grep -E 'NEEDED|SONAME' || true

cp proot "../$JNI/libproot.so"
cp loader "../$JNI/libproot-loader.so"
cp libtalloc.so "../$JNI/libtalloc.so"
cp libandroid-shmem.so "../$JNI/libandroid-shmem.so"

echo "== Every library need must be shipped or part of Android"
SYSTEM_LIBS="libc.so libm.so libdl.so liblog.so"
missing=0
for f in ../$JNI/*.so; do
  for need in $(readelf -d "$f" | awk -F'[][]' '/NEEDED/{print $2}'); do
    if ! echo " $SYSTEM_LIBS " | grep -q " $need " && [ ! -f "../$JNI/$need" ]; then
      echo "MISSING: $(basename "$f") needs $need"; missing=1
    fi
  done
  readelf -d "$f" | grep -qE 'RUNPATH|RPATH' && { echo "RPATH left in $(basename "$f")"; missing=1; }
done
[ $missing -eq 0 ] || { echo "Library check failed"; exit 1; }
echo "all library needs satisfied"

echo "== Debian base ($DEBIAN_IMAGE, arm64)"
docker pull -q --platform linux/arm64 "$DEBIAN_IMAGE"
cid=$(docker create --platform linux/arm64 "$DEBIAN_IMAGE" /bin/true)
docker export "$cid" | gzip -6 > "../$ASSETS/debian-rootfs.tar.gz"
docker rm "$cid" >/dev/null
docker image inspect --format '{{index .RepoDigests 0}}' "$DEBIAN_IMAGE" | sed 's/^/image digest: /'

cd ..
rm -rf build-tmp
echo "== Files placed"
sha256sum "$JNI"/* "$ASSETS"/debian-rootfs.tar.gz
du -h "$JNI"/* "$ASSETS"/debian-rootfs.tar.gz
