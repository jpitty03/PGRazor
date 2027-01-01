# PGRazor Root

PGRazor Root is a separate installer (`dev.pgrazor.root`) for the official, Niantic-signed Pokémon GO app. It carries a Zygisk module and installs it through Magisk 27+, KernelSU, or APatch. KernelSU and APatch also need a Zygisk provider. The patched `PGRazor.apk` remains the non-root build.

## Ptraced injection (no Zygisk, no reboot)

The installer can also load PGRazor into the running game by ptrace, which needs no Zygisk provider and no reboot. Tap **Start** to inject into the running game, or enable **Auto Injection** to let the installer re-inject automatically after the game (re)starts. Injection is per game launch: after a reboot or a force-stop without Auto Injection, tap Start again. The Zygisk module below remains the fall-back for setups where ptrace injection is unavailable.

Auto Injection runs a foreground service that polls for the game every few seconds and injects once per launch; it keeps a persistent notification and uses a little extra battery while on. It is best-effort: if an injection fails it is not retried automatically for that launch, so tap **Start** to retry. Turn Auto Injection off to stop the service.

Rooted and non-rooted builds are maintained together on main and produced by the same release workflow. Rooted support remains experimental: native hook installation can still fail on some Samsung devices. Installing the module does not modify the game's APK or its signing certificate.

If the overlay works but native features stay unavailable, check `native-bootstrap-pending` and `native-runtime-health` in Run log. The loader tries already-loaded system libraries when the default Android loader symbol is unavailable; it never loads a second game runtime. A symbol-unavailable or namespace-open-null reason needs a device-specific log. If bootstrap succeeds but `native-runtime-start` reports `scheduler-install` / `invoke-hook` with `invokeRc=-1`, native gameplay did not start; Re-check in the installer only reads status and does not retry those hooks. If Shundo Sniper reports an account wait, open Switch account for details; an unfinished account restoration keeps automation paused until the game restarts and verifies the account.

## Installation

1. Install `PGRazor-Root.apk` and open it.
2. Check status and grant the installer root access in your root manager.
3. Confirm that the official game version matches the version displayed by the installer.
4. Tap Install, review the result, and reboot when prompted.
5. Open Pokémon GO. The PGRazor panel appears when the module starts successfully.

To turn it off, disable the `pgrazor` module in your root manager and reboot. Uninstalling the installer APK alone does not uninstall the module.

For manual installation, install `PGRazor-Root-module.zip` through your root manager's module installer and reboot. Use the official game version supported by that release. You can also install `PGRazor-Root.apk` for status checks and automatic account-switch restarts; you do not need to install the module again through the APK. Without the installer APK, account switches require manually closing and reopening the game. `PGRazor.apk` is the separate non-root patched game, not the Root companion APK.

The runtime requires the exact packaged game version and official signing certificate. A newer game is not automatically accepted just because Java bridge names still match: native gameplay also depends on the supported game build. Root status and Zygisk configuration do not by themselves prove injection succeeded; the in-game Run log records startup.

## Build

Use the SDK, JDK, pinned NDKs, and signing environment described in [BUILDING.md](BUILDING.md). From the repository root:

```powershell
py -3.12 -B pgrazor/rooted.py pgrazor/input/game.apkm --download --output dist/release
```

`--skip-build` reuses the existing DEX only after validating its source fingerprints. `--module-only` produces the module ZIP for development without the installer. The source APK/APKM must have the trusted game certificate; bridge validation runs before packaging.

Each run lives in `pgrazor/build/rooted/<run>/` and records module, payload, DEX, installer hashes, supported game version, and architectures in `report.json`. Release output contains `PGRazor-Root.apk`, `PGRazor-Root-module.zip`, `root-build-info.json`, and checksum entries for both Root downloads in `SHA256SUMS.txt`. The release workflow uploads both APKs and the manual module ZIP as build artifacts and, when publication is requested, as release assets. Publication remains a separate workflow input.

`cleanup.ps1 -RootedOnly` previews rooted cleanup; add `-Apply` to execute it. Packaging invokes this cleanup after completing its report. Copied `input-*.apk` files are expendable once a complete module has been verified. The latest three run folders and `pinnedRootedRuns` entries in local `build-retention.json` protect module/installer outputs. Keep the deployed candidate and a tested rollback pinned. Cleanup preserves reports, original inputs, source, and keys, and writes a receipt under `build/cleanup/`.

## Startup and native binding

The Zygisk loader selects only the game's main process, reads the DEX and payload before specialization, then starts the Java runtime as the game UID. The runtime verifies the game target, installs the Java bridges, and calls the shared PGRazor startup. A partial bridge installation remains inactive and forwards original calls.

On MuMu, ART hooks use the process's real x86_64 ABI, determined from `/proc/self/exe`. Gameplay uses the translated ARM64 core. Rooted native loading waits for Unity's render message so the game can establish its translated library namespace first.

The native bootstrap first retains its existing `dlopen(..., RTLD_NOLOAD)` lookup. If Android namespace separation prevents that lookup, it discovers an exact, unique loaded image and uses Android's loader with that image's namespace. It retains `RTLD_NOLOAD`, never force-loads another IL2CPP runtime, and leaves unsupported loaders unavailable. The mechanism follows the caller-address namespace selection in [Android's dynamic linker](https://android.googlesource.com/platform/bionic/+/master/linker/linker.cpp) and [libdl](https://android.googlesource.com/platform/bionic/+/master/libdl/libdl.cpp).

Native startup is confirmed by `native-bootstrap-ready` followed by `native-scheduler-ready`. These markers establish binding and scheduler startup; feature behavior still requires gameplay checks. Shared changes also require a patched APK device regression check before a public release.

The standalone native checks can be reproduced against a reviewed core:

```powershell
py -3.12 -B pgrazor/native_harness.py runtime_bootstrap runtime_bootstrap_namespace --serial DEVICE_SERIAL --adb PATH_TO_ADB
```

These harnesses do not operate the game. Their receipts record the actual library hash and test output.

### ARM64 hook chaining

The unreleased Root loader payload fixes a startup crash observed with Vector on
an Android 17 OnePlus 15. PGRazor's private ART engine can install a 12-byte
ADRP/ADD/BR jump before Vector installs its 16-byte LDR/BR/address jump on the
same function. A backup returning to the original function at byte 12 then
executes Vector's address literal. The ART build now relocates at least 16 bytes
on ARM64, so that backup resumes beyond the later patch. The pinned vendor
sources and the gameplay hook engine are unchanged. This corrects the observed
overwrite sequence; it does not establish compatibility with every hook engine,
patch width, module order or device.

After building ART with `art_build.py`, enable the standalone regression in the
generated ARM64 CMake directory:

```powershell
cmake -S pgrazor/art -B pgrazor/build/art/RUN/arm64-v8a/cmake -DPGRAZOR_ART_CHAIN_TEST=ON
cmake --build pgrazor/build/art/RUN/arm64-v8a/cmake --target pgrazor_art_chain_test
adb push pgrazor/build/art/RUN/arm64-v8a/cmake/pgrazor_art_chain_test /data/local/tmp/
adb shell chmod 755 /data/local/tmp/pgrazor_art_chain_test
adb shell /data/local/tmp/pgrazor_art_chain_test
```

Replace `RUN` with the completed build's directory. The fixture installs the
production ART Dobby hook on its own function, then replaces that entry with a
16-byte absolute jump that chains through the first hook. It checks the original
backup and both replacements. It runs in a separate process, needs no root, and
is excluded from the payload. Disabling only the relocation correction in a
separate control build reproduces SIGILL on the tested phone. Both ART ABIs
compile; live startup validation covers the OnePlus ARM64 configuration, not
MuMu or non-root gameplay.

## Rooted UI

Run log opens inside the game and saves the current log segment to the game's external files folder. **Save log + settings (.zip)** includes that log and a single-line `settings.json` snapshot of feature preferences; plain-text export is also available. The settings snapshot excludes login tokens, account data and saved locations. Logs include hook failure reasons, account and VGP+ readiness, native execution health, phone details and passive root indicators. Hidden root may not be detected; the session also identifies the rooted runtime explicitly.

Settings backup also uses the external files folder, at `PGRazor-settings.json`; copy the file elsewhere before uninstalling the game. Import reads the same path and asks before replacing settings.

Account switches are queued durably and applied before Unity starts in the next process. The installer provides a foreground restart helper so it can reopen the game after the old process exits. Module-only installs without the installer require manually closing and reopening the game. The helper accepts only requests whose calling package is the official game and performs no root or account-data operations. The game's official APK does not need PGRazor activities added to its manifest.

The pinned Zygisk API is v5, whose [upstream compatibility table](https://github.com/topjohnwu/zygisk-module-sample#api) requires Magisk 27 or newer. Older Magisk versions are rejected by the installer. KernelSU/APatch require a provider supporting API v5.
