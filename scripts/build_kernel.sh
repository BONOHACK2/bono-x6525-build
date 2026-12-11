#!/bin/sh
# X6525 (UMS9230) mainline kernel build — runs on GitHub Actions ubuntu-24.04-arm.
# Self-contained: clones the PINNED upstream kernel, drops in our board DTS,
# builds Image + DTB + minimal busybox initramfs, uploads artifacts + logs.
# No firmware blobs, no credentials, no device access.
set -eu
PIN=4a5b97b821b846f9a25a99a4fdcb3040fd910965
cd "$(dirname "$0")/.."
ROOT=$(pwd)
OUT="$ROOT/out"; mkdir -p "$OUT"
: > "$OUT/build.log"

log() { echo "$@" | tee -a "$OUT/build.log"; }

log "== toolchain =="
gcc --version | head -1 | tee -a "$OUT/build.log"
dtc --version 2>&1 | head -1 | tee -a "$OUT/build.log" || true

log "== clone pinned kernel source =="
git clone --depth 1 --filter=blob:none --branch ums9230 \
  https://codeberg.org/ums9230-mainline/linux.git "$ROOT/linux" >>"$OUT/build.log" 2>&1
cd "$ROOT/linux"
git fetch --depth 1 origin "$PIN" >>"$OUT/build.log" 2>&1
git checkout -q "$PIN"
HEAD=$(git rev-parse HEAD)
log "HEAD=$HEAD"
if [ "$HEAD" != "$PIN" ]; then echo "PIN MISMATCH" | tee -a "$OUT/build.log"; exit 1; fi

log "== integrate X6525 DTS =="
cp "$ROOT/device/ums9230-infinix-x6525.dts" arch/arm64/boot/dts/sprd/
grep -q 'ums9230-infinix-x6525.dtb' arch/arm64/boot/dts/sprd/Makefile || \
  sed -i 's|ums9230-reeder-s19mps.dtb.*|&\n\t\tums9230-infinix-x6525.dtb\t\\|' \
    arch/arm64/boot/dts/sprd/Makefile

log "== integrate TD4160 panel driver =="
cp "$ROOT/drivers/panel-omnivision-td4160.c" drivers/gpu/drm/panel/
cat >> drivers/gpu/drm/panel/Kconfig <<'EOF'

config DRM_PANEL_OMNIVISION_TD4160
	tristate "OmniVision TD4160 DSI panel (Infinix X6525)"
	depends on OF
	depends on DRM_MIPI_DSI
	depends on BACKLIGHT_CLASS_DEVICE
	help
	  Say Y here if you want to enable support for the OmniVision TD4160
	  MIPI DSI panel (TXD/HX variants, 720x1612) as found in the Infinix
	  Smart 8 (X6525). Init sequences recovered from stock DTBO overlay.
EOF
echo 'obj-$(CONFIG_DRM_PANEL_OMNIVISION_TD4160) += panel-omnivision-td4160.o' >> drivers/gpu/drm/panel/Makefile

log "== integrate OmniVision TCM touchscreen driver (downstream port) =="
cp -r "$ROOT/drivers/omnivision_tcm" drivers/input/touchscreen/
echo 'source "drivers/input/touchscreen/omnivision_tcm/Kconfig"' >> drivers/input/touchscreen/Kconfig
echo 'obj-$(CONFIG_TOUCHSCREEN_OMNIVISION_TCM) += omnivision_tcm/' >> drivers/input/touchscreen/Makefile

log "== config =="
export ARCH=arm64
make defconfig >>"$OUT/build.log" 2>&1
./scripts/config \
  -e ARCH_SPRD -e I2C_SPRD -e I2C_SPRD_HW_V2 -e SPI_SPRD -e SPI_SPRD_ADI \
  -e PINCTRL_SPRD -e PINCTRL_SPRD_UMS9230 -e GPIO_PMIC_EIC_SPRD \
  -e MFD_SC27XX_PMIC -e REGULATOR_SC2730 -e REGULATOR_UMP518 \
  -e DRM -e DRM_SPRD -e SPRD_IOMMU -e SPRD_PM_DOMAINS \
  -e DRM_SIMPLEDRM -e BACKLIGHT_CLASS_DEVICE -e DRM_PANEL_OMNIVISION_TD4160 \
  -e DRM_FBDEV_EMULATION -e SCSI_UFS_SPRD \
  -e USB_MUSB_HDRC -e USB_MUSB_DUAL_ROLE -e USB_MUSB_SPRD -e PHY_SPRD_USB2 \
  -e USB_GADGET -e USB_LIBCOMPOSITE -e USB_CONFIGFS -e USB_CONFIGFS_SERIAL \
  -e TYPEC -e TYPEC_TCPM -e TYPEC_SC27XX_PD \
  -e TOUCHSCREEN_OMNIVISION_TCM -e TOUCHSCREEN_OMNIVISION_TCM_CORE \
  -e TOUCHSCREEN_OMNIVISION_TCM_TOUCH -e TOUCHSCREEN_OMNIVISION_TCM_DEVICE \
  -e TOUCHSCREEN_OMNIVISION_TCM_SPI -d TOUCHSCREEN_OMNIVISION_TCM_I2C
make olddefconfig >>"$OUT/build.log" 2>&1
cp .config "$OUT/kernel.config"

log "== build DTB + Image =="
touch arch/arm64/boot/dts/sprd/ums9230-infinix-x6525.dts
make -j"$(nproc)" Image sprd/ums9230-infinix-x6525.dtb >>"$OUT/build.log" 2>&1

log "== dtb validation (dtc round-trip) =="
dtc -I dtb -O dts arch/arm64/boot/dts/sprd/ums9230-infinix-x6525.dtb -o /dev/null >>"$OUT/build.log" 2>&1 \
  && log "DTB_VALID: dtc decompile OK" || log "DTB_VALID: FAIL (see log)"

log "== minimal busybox initramfs (diagnostics) =="
mkdir -p "$ROOT/initramfs/bin" "$ROOT/initramfs/proc" "$ROOT/initramfs/sys" "$ROOT/initramfs/dev"
cp /bin/busybox "$ROOT/initramfs/bin/" 2>/dev/null || cp "$(command -v busybox)" "$ROOT/initramfs/bin/"
for a in sh mount cat ln; do ln -sf busybox "$ROOT/initramfs/bin/$a"; done
cat > "$ROOT/initramfs/init" <<'INITEOF'
#!/bin/sh
/bin/mount -t proc proc /proc
/bin/mount -t sysfs sys /sys
/bin/mount -t devtmpfs dev /dev
echo "x6525: userspace up"
# USB diagnostic gadget (configfs ACM serial -> /dev/ttyGS0 on host)
/bin/mount -t configfs none /sys/kernel/config 2>/dev/null
cd /sys/kernel/config/usb_gadget 2>/dev/null && {
  mkdir -p g1 && cd g1
  echo 0x0525 > idVendor; echo 0xa4a7 > idProduct
  mkdir -p strings/0x409
  echo "BONO-X6525" > strings/0x409/serialnumber
  echo "BONO" > strings/0x409/manufacturer
  echo "X6525 diag" > strings/0x409/product
  mkdir -p configs/c.1/strings/0x409
  echo "diag" > configs/c.1/strings/0x409/configuration
  mkdir -p functions/acm.usb0
  ln -s functions/acm.usb0 configs/c.1/ 2>/dev/null
  for u in /sys/class/udc/*; do echo "$(basename "$u")" > UDC 2>/dev/null && break; done
}
if [ -e /dev/ttyGS0 ]; then
  setsid sh -c 'exec sh </dev/ttyGS0 >/dev/ttyGS0 2>&1' &
fi
exec /bin/sh
INITEOF
chmod +x "$ROOT/initramfs/init"
(cd "$ROOT/initramfs" && find . -print0 | cpio --null -o -H newc --owner 0:0 --reproducible 2>/dev/null | gzip -9n > "$OUT/initramfs.cpio.gz")

log "== collect artifacts =="
cp arch/arm64/boot/Image "$OUT/kernel-Image"
cp arch/arm64/boot/dts/sprd/ums9230-infinix-x6525.dtb "$OUT/ums9230-infinix-x6525.dtb"
{ cd "$OUT" && sha256sum kernel-Image ums9230-infinix-x6525.dtb kernel.config initramfs.cpio.gz > SHA256SUMS; }
log "BUILD_SUCCESS"
ls -l "$OUT" | tee -a "$OUT/build.log"
