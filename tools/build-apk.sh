#!/usr/bin/env bash
# From the repository root: bash tools/build-apk.sh [--watch]
set -euo pipefail
cd "$(dirname "$0")/.."
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.3.13750724}"
export PGRAZOR_ART_NDK="${PGRAZOR_ART_NDK:-$ANDROID_HOME/ndk/29.0.14206865}"
py="${PYTHON:-python3}"
input="${PGRAZOR_INPUT:-pgrazor/input/game.apkm}"
[[ -f "$input" ]] || { echo "Missing game package: $input" >&2; exit 1; }
if [[ ${1:-} == --watch ]]; then
    exec "$py" -B - <<'PY'
from pathlib import Path
import subprocess, time

def snapshot():
    root = Path("pgrazor")
    paths = list(root.glob("*.py")) + [root/"VERSION", root/"AndroidManifest.xml"]
    for folder in ("src", "native", "art", "assets", "branding", "vendor"):
        paths.extend((root/folder).rglob("*"))
    result = {}
    for p in paths:
        if "__pycache__" in p.parts or p.name.startswith((".", "#")) or p.name.endswith("~"):
            continue
        try:
            if p.is_file():
                result[p] = p.stat().st_mtime_ns
        except FileNotFoundError:
            pass
    return result

try:
    built = None
    while True:
        current = snapshot()
        if current != built:
            time.sleep(2)
            if snapshot() != current:
                continue
            built = current
            status = subprocess.run(["bash", "tools/build-apk.sh"]).returncode
            print("Build failed." if status else "Build complete.", "Watching for saves (Ctrl+C to stop).", flush=True)
        time.sleep(2)
except KeyboardInterrupt:
    pass
PY
fi
[[ $# == 0 ]] || { echo "Usage: bash tools/build-apk.sh [--watch]" >&2; exit 2; }
out="$PWD/pgrazor/build/ide"
mkdir -p "$out"
stage=$(mktemp -d "$out/.candidate.XXXXXXXX")
trap 'rm -rf "$stage"' EXIT
"$py" -B pgrazor/nonroot.py --apk "$input" 2>&1 | tee "$stage/package.log"
run=$(sed -n 's/^Packaged: //p' "$stage/package.log" | tail -1)
[[ -n "$run" && -f "$run/report.json" ]] || { echo "Missing packaging report" >&2; exit 1; }
"$py" -B pgrazor/release_apk.py --run "$run" --output "$stage"
(cd "$stage" && shasum -a 256 -c SHA256SUMS.txt)
for name in build-info.json SHA256SUMS.txt PGRazor.apk.idsig PGRazor.apk; do
    if [[ -f "$stage/$name" ]]; then mv -f "$stage/$name" "$out/$name"; fi
done
echo "Verified APK: $out/PGRazor.apk"
