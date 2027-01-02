"""Compile the standalone-injector natives (injector binary + bootstrap .so) per ABI.

Mirrors native_build.py's loader flow: sources fingerprinted, output cached under
build/inject-cache/<fingerprint>/<abi>/. Run it standalone for fast rebuilds; the
packaging wiring that calls it from the installer build lands with that PR.
"""
import hashlib
import platform
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SRC = ROOT / 'native' / 'inject'
CACHE = ROOT / 'build' / 'inject-cache'
# arm64 for phones; x86_64 for the MuMu emulator, where ART and the JVM run as native x86_64
# even though the game is ARM under the native bridge. remote_arch.h carries the per-CPU layer.
TRIPLES = {'arm64-v8a': 'aarch64-linux-android28', 'x86_64': 'x86_64-linux-android28'}
SOURCES = ('pgrazor-inject.c', 'remote.c', 'remote.h', 'remote_arch.h', 'bootstrap.c', 'pgrazor-inject.h')


def ndk_home():
    import native_build
    ndk, _version = native_build.resolve_ndk(ROOT)
    return Path(ndk).resolve()


def compiler(abi):
    ndk = ndk_home()
    tag = 'windows-x86_64' if platform.system() == 'Windows' else (
        'darwin-x86_64' if platform.system() == 'Darwin' else 'linux-x86_64')
    base = ndk / 'toolchains' / 'llvm' / 'prebuilt' / tag / 'bin'
    triple = TRIPLES[abi]
    suffix = '.cmd' if tag == 'windows-x86_64' else ''
    candidate = base / (triple + '-clang' + suffix)
    if candidate.exists():
        return [str(candidate)]
    clang = next((base / name for name in ('clang' + suffix, 'clang') if (base / name).exists()), None)
    if clang is None:
        raise RuntimeError('no clang under ' + str(base))
    sysroot = str(ndk / 'toolchains' / 'llvm' / 'prebuilt' / tag / 'sysroot')
    return [str(clang), '--target=' + triple, '--sysroot=' + sysroot]


def build(abis=('arm64-v8a',), outdir=None):
    """Compile (and cache) the injector + bootstrap for the given ABIs.

    Returns {abi: {'inject': Path, 'bootstrap': Path}}. When outdir is given, the
    binaries are copied there under conventional names instead of returned from cache.
    """
    digest = hashlib.sha256()
    for name in SOURCES:
        digest.update(name.encode())
        digest.update((SRC / name).read_bytes())
    fingerprint = digest.hexdigest()[:16]
    cache = CACHE / fingerprint
    result = {}
    for abi in abis:
        source_dir = cache / abi
        inject = source_dir / 'pgrazor-inject'
        bootstrap = source_dir / 'libpgrazor-bootstrap.so'
        inject.parent.mkdir(parents=True, exist_ok=True)
        cc = compiler(abi)
        for target, extra, files in (
                (inject, ['-s'], ['pgrazor-inject.c', 'remote.c']),
                (bootstrap, ['-s', '-fPIC', '-shared', '-Wl,-z,max-page-size=16384'], ['bootstrap.c'])):
            sources = [SRC / name for name in files]
            newest = max(s.stat().st_mtime for s in sources)
            if target.exists() and target.stat().st_mtime >= newest:
                continue
            command = cc + ['-O2'] + extra + ['-o', str(target)] + [str(SRC / name) for name in files]
            print('compiling', target.name, 'for', abi, flush=True)
            subprocess.run(command, check=True)
        result[abi] = {'inject': inject, 'bootstrap': bootstrap}
    if outdir is None:
        return result
    outdir = Path(outdir)
    outdir.mkdir(parents=True, exist_ok=True)
    final = {}
    for abi, paths in result.items():
        inject = outdir / ('pgrazor-inject-' + abi)
        bootstrap = outdir / ('libpgrazor-bootstrap-' + abi + '.so')
        for source, target in ((paths['inject'], inject), (paths['bootstrap'], bootstrap)):
            if not target.exists() or target.stat().st_size != source.stat().st_size:
                target.write_bytes(source.read_bytes())
        final[abi] = {'inject': inject, 'bootstrap': bootstrap}
    return final


if __name__ == '__main__':
    print(build())
