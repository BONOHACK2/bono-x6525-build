#!/usr/bin/env python3
"""Source-free packer for Unisoc (UMS9230) boot images.

Everything the Android bootloader (LK) needs is written here directly, so no
AOSP mkbootimg/avbtool and no vendor blob is required.

  mkimages.py dtbo <fdt> <out> [id]        FDT -> Unisoc/LK DTB container
  mkimages.py boot <Image> <initramfs.gz> <out> [cmdline]
  mkimages.py avb  <boot.img> <partition_size> <salt_hex>
  mkimages.py vendor-boot <vramdisk.gz> <dtb_container> <out>
  mkimages.py verify <boot.img>

Origin: adapted from fahrulseptiana/s681ln-mainline (GPL-2.0).
X6525 adaptation notes: boot partition 67108864 B, vendor_boot 104857600 B,
dtbo 8388608 B (from stock BoardConfig-verified sizes). DTB goes in
vendor_boot (Longcheer LK takes machine DTB from there); dtbo carries only
the sc-id overlay. Flash boot_a + vendor_boot_a (+dtbo_a) via spd_dump.
"""

import hashlib
import struct
import sys

PAGE = 4096
DTBO_MAGIC = 0xD7B7AB1E
BOOT_MAGIC = b"ANDROID!"
VNDR_MAGIC = b"VNDRBOOT"
FDT_MAGIC = b"\xd0\x0d\xfe\xed"


def pad(data, page=PAGE):
    return data + b"\0" * (-len(data) % page)


def cmd_dtbo(fdt_path, out_path, dtb_id="0"):
    dtb = open(fdt_path, "rb").read()
    if dtb[:4] != FDT_MAGIC:
        sys.exit(f"{fdt_path}: not an FDT blob")
    total = 64 + len(dtb)
    hdr = struct.pack(">8I", DTBO_MAGIC, total, 32, 32, 1, 32, 2048, 0)
    ent = struct.pack(">8I", len(dtb), 64, int(dtb_id, 0), 0, 0, 0, 0, 0)
    open(out_path, "wb").write(hdr + ent + dtb)
    print(f"{out_path}: {total} bytes (fdt {len(dtb)}, id {dtb_id})")


def cmd_boot(kernel_path, ramdisk_path, out_path, cmdline=""):
    kernel = open(kernel_path, "rb").read()
    ramdisk = open(ramdisk_path, "rb").read()
    hdr = (BOOT_MAGIC + struct.pack("<4I", len(kernel), len(ramdisk), 0, 1584)
           + struct.pack("<4I", 0, 0, 0, 0) + struct.pack("<I", 4)
           + cmdline.encode().ljust(1536, b"\0") + struct.pack("<I", 0))
    img = pad(hdr) + pad(kernel) + pad(ramdisk)
    open(out_path, "wb").write(img)
    print(f"{out_path}: {len(img)} bytes (kernel {len(kernel)}, ramdisk {len(ramdisk)})")


def cmd_vendor_boot(vramdisk_path, dtb_path, out_path):
    vramdisk = open(vramdisk_path, "rb").read()
    dtb = open(dtb_path, "rb").read()
    entry = (struct.pack("<3I", len(vramdisk), 0, 1) + b"\0" * 32
             + struct.pack("<16I", *([0] * 16)))
    hdr = (VNDR_MAGIC + struct.pack("<5I", 4, PAGE, 0x10008000, 0x11000000,
                                    len(vramdisk))
           + b"\0" * 2048
           + struct.pack("<I", 0x10000100)
           + b"\0" * 16
           + struct.pack("<2IQ", 2128, len(dtb), 0x1f00000)
           + struct.pack("<4I", len(entry), 1, len(entry), 0))
    img = pad(hdr) + pad(vramdisk) + pad(dtb) + pad(entry)
    open(out_path, "wb").write(img)
    print(f"{out_path}: {len(img)} bytes (vramdisk {len(vramdisk)}, dtb {len(dtb)})")


def make_vbmeta_hash_footer(image, partition_size, salt, partition=b"boot"):
    """libavb hash footer, algorithm NONE (same bytes as avbtool add_hash_footer)."""
    orig = len(image)
    digest = hashlib.sha256(salt + image).digest()
    release = b"avbtool 1.3.0"
    following = 8 + 32 + 16 + 60 + len(partition) + len(salt) + len(digest)
    body = struct.pack("!QQQ32sLLLL60s", 2, following, orig, b"sha256",
                       len(partition), len(salt), len(digest), 0, b"")
    desc = body + partition + salt + digest
    aux = desc + b"\0" * (-len(desc) % 64)
    hdr = struct.pack(
        "!4s2L2QL2Q2Q2Q2Q2QQLL47sx80x",
        b"AVB0", 1, 0,
        0, len(aux),
        0,
        0, 0, 0, 0,
        len(desc), 0,
        len(desc), 0,
        0, len(desc),
        0, 0, 0,
        release)
    vbmeta = hdr + aux
    out = bytearray(image) + vbmeta
    out += b"\0" * (partition_size - 64 - len(out))
    out += struct.pack("!4s2L3Q", b"AVBf", 1, 0, orig, orig, len(vbmeta))
    out += b"\0" * 28
    assert len(out) == partition_size
    return bytes(out), digest


def cmd_avb(img_path, partition_size, salt_hex):
    image = open(img_path, "rb").read()
    if len(image) % PAGE:
        sys.exit("boot image is not page aligned")
    out, digest = make_vbmeta_hash_footer(image, int(partition_size, 0),
                                          bytes.fromhex(salt_hex))
    open(img_path, "wb").write(out)
    print(f"{img_path}: {len(out)} bytes (sha256 salt||image = {digest.hex()})")


def cmd_verify(img_path):
    f = open(img_path, "rb").read()
    ks, rs, osv, hs = struct.unpack("<4I", f[8:24])
    hv = struct.unpack("<I", f[40:44])[0]
    print(f"magic {f[:8]!r} header_version {hv} header_size {hs}")
    print(f"kernel {ks} bytes, ramdisk {rs} bytes")
    vbmeta_off = struct.unpack("!Q", f[-44:-36])[0]
    desc = f[vbmeta_off + 256:vbmeta_off + 256 + 200]
    tag, _, size, algo = struct.unpack("!QQQ32s", desc[:56])
    name_len, salt_len, dig_len, _flags = struct.unpack("!4L", desc[56:72])
    base = 72 + 60
    name = desc[base:base + name_len]
    salt = desc[base + name_len:base + name_len + salt_len]
    stored = desc[base + name_len + salt_len:base + name_len + salt_len + dig_len]
    calc = hashlib.sha256(salt + f[:vbmeta_off]).digest()
    print(f"vbmeta at {vbmeta_off}, descriptor tag {tag}, image_size {size}, "
          f"algorithm {algo.rstrip(bytes(1))!r}, partition {name.decode()}")
    print(f"digest stored {stored.hex()}")
    print(f"digest recomputed {calc.hex()} -> {'OK' if calc == stored else 'MISMATCH'}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    cmd, args = sys.argv[1], sys.argv[2:]
    if cmd == "dtbo":
        cmd_dtbo(*args)
    elif cmd == "boot":
        cmd_boot(*args)
    elif cmd == "avb":
        cmd_avb(*args)
    elif cmd == "vendor-boot":
        cmd_vendor_boot(*args)
    elif cmd == "verify":
        cmd_verify(*args)
    else:
        sys.exit(__doc__)
