# HALOJPT experimental firmware

Target board: Brilliant Labs Halo. Base: [upstream firmware at e59b4df](https://github.com/brilliantlabsAR/halo-firmware/tree/e59b4dfcfac5a080707418c97eb032ff31e22183). The patch replaces the upstream startup logo with HALOJPT and exposes `frame.FIRMWARE_FAMILY`. Cloud requests, account credentials, conversation state and transcription run on the host.

1. Follow the [upstream build setup](https://github.com/brilliantlabsAR/halo-firmware/blob/e59b4dfcfac5a080707418c97eb032ff31e22183/applications/halo/SETUP.md), with Zephyr SDK 0.16.5 and the ARM toolchain.
2. In the manifest repository check out commit `e59b4dfcfac5a080707418c97eb032ff31e22183`. Run `git apply --check /path/to/owner-build.patch`, then `git apply /path/to/owner-build.patch`. Update the workspace's pinned dependencies with `west update`.
3. Build with `RELEASE=1 ZEPHYR_TOOLCHAIN_VARIANT=zephyr west build --sysbuild -b halo alif/applications/halo -p` from the initialized workspace root. The signed OTA image is under `build/halo/zephyr/zephyr.signed.bin`. Build metadata can differ with the local Git revision.
4. Verify an image with `imgtool verify -k bootloader/mcuboot/root-rsa-2048.pem path/to/image.bin`. The published release includes SHA-256 checksums for the exact packaged files.

The firmware uses upstream's publicly distributed RSA-2048 development signing key. Verification checks integrity against that key. Anyone with upstream's development key can sign another image. Version 0.8.33+0 is also used upstream. The installed board must be identified independently before any device test.

The release image has compiled and passed image verification. It has not been boot-tested on a physical Halo. Review the [upstream test-boot and recovery documentation](https://github.com/brilliantlabsAR/halo-firmware/blob/e59b4dfcfac5a080707418c97eb032ff31e22183/applications/halo/FLASHING.md) before deciding whether to test on hardware. A successful early self-confirm can limit automatic rollback. No installer in this project flashes a device.

The upstream Alif terms are included in UPSTREAM-LICENSE.txt. Source-file licenses and third-party notices remain with upstream components.
