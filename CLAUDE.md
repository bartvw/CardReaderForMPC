# CLAUDE.md

**Card Reader for MPC**: an Android app that reads the SD card of an Akai MPC Sample over the USB cable. Read-only.

## How it works
- The MPC's USB gadget includes a network card (NCM). The app asks Android for that Ethernet network without requiring internet, so Wi-Fi and mobile data stay on, and uses SFTP to `root@192.168.155.1` (no password).
- This needs Developer Mode on the MPC; nothing is installed or changed there.
- `Mpc` finds the network, `MpcClient` does SFTP (no Android code, so it can be tested in Docker), `MpcKex` adds ssh-ed25519 to JSch 0.1.55, `MpcProvider` is the source in Android's file picker, `Player` previews audio.
- The MPC sometimes boots without an IPv4 address (systemd-networkd: usb0 "Failed to configure DHCPv6 client"). Restarting it with the cable plugged in helped. Don't change anything on the MPC to work around it without asking.

## Rules
- Never add write operations on the MPC. Ask the owner before any change to the MPC itself.
- Supply chain: only Ubuntu's signed apt archive and Google's SDK zips, pinned in `toolchain/`. No Gradle, no Maven. Ask before adding a source.
- UI texts in English. No trademarked logos or fonts.
- Android package id stays `nl.bart.mpcexports`, and `keys/` (not in git) signs the app: without it the app can't be updated.

## Build and test
```sh
docker build --platform linux/amd64 -t mpc-exports-build toolchain/   # once
sh build.sh           # offline; out/mpc-exports.apk
sh test/run-test.sh   # offline; must print ALL PASS
adb install -r out/mpc-exports.apk
```
`toolchain/dl/` (not in git) needs the two zips named in `toolchain/SHA256SUMS`, from https://dl.google.com/android/repository/.
`test/demo/build-demo.sh` builds `out/demo.apk`, the same screens with made-up files, for `docs/screenshot.png`. Never use real file names there, and crop the status bar.
`test/RealMpc.java` lists and reads from a real MPC.
