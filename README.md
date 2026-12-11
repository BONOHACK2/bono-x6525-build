# BONO X6525 — kernel build repo (GitHub Actions)

Builds a mainline ARM64 kernel + X6525 DTB for the Infinix Smart 8 (UMS9230/T606)
and a minimal busybox initramfs, on GitHub-hosted `ubuntu-24.04-arm` runners.

## Contents (complete — nothing else is uploaded)
- `.github/workflows/build-kernel.yml` — manual-trigger CI build
- `scripts/build_kernel.sh` — clone pinned kernel → integrate DTS → config → build → checksum
- `device/ums9230-infinix-x6525.dts` — board device tree (experimental)

Explicitly NOT in this repo: firmware images, the corrupted Windows kernel tree,
credentials, personal/device identifiers.

## Upstream pin
`codeberg.org/ums9230-mainline/linux`, branch `ums9230`,
commit `4a5b97b821b846f9a25a99a4fdcb3040fd910965` (verified tip).

## Run
Actions tab → "bono-x6525-kernel" → Run workflow. Download the artifact bundle
(kernel-Image, DTB, initramfs, kernel.config, SHA256SUMS, build.log).

## Cost
Public repository: GitHub-hosted standard runners are free.
Private repository: minutes are billed against your allowance — check
Settings → Billing before choosing private.
