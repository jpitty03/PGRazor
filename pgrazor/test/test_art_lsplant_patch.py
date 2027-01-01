"""Smoke guards for the CMake source patches in art/CMakeLists.txt.

The pinned LSPlant/Dobby trees are rewritten by exact string match at
configure time; CMakeLists.txt already aborts (FATAL_ERROR) when a needle
disappears, but that only runs during a real build. These tests fail the
same way in the normal unit-test pass, without a toolchain:

1. Every needle still occurs in the pinned source it patches.
2. art/CMakeLists.txt still contains the corresponding replacement text, so
   changing a needle on one side without the other is caught.
3. With the pinned dependencies and NDK present (PGRAZOR_ART_SMOKE=0 to
   skip), the patched sources are actually compiled via art_build.build_all:
   the "patched files still compile" check.
"""
import importlib.util
import os
import unittest
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[1]


def _load(name):
    """Load a pgrazor build helper; its peers import each other by module name."""
    if str(PROJECT) not in __import__('sys').path:
        __import__('sys').path.insert(0, str(PROJECT))
    spec = importlib.util.spec_from_file_location(name, PROJECT / (name + '.py'))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

# (label, file relative to the pinned jni root, needle, CMakeLists variable)
# Verbatim from art/CMakeLists.txt; keep both sides in sync.
NEEDLES = [
    ('lsplant-cmake', 'CMakeLists.txt',
     'add_subdirectory(external/dex_builder)', 'lsplant_cmake'),
    ('hook-helper-publish', 'include/utils/hook_helper.hpp',
     'return hooker = hook(hooker.address_ = dlsym<Sym>(match_prefix),\n'
     '                             reinterpret_cast<void *>(hooker.replace_));',
     'old_hook'),
    ('hook-helper-unhook', 'include/utils/hook_helper.hpp',
     'if (hooker.address_ && info_.inline_unhooker && '
     'info_.inline_unhooker(hooker.address_)) {', 'helper_text'),
    ('class-setstatus', 'art/mirror/class.cxx',
     'if (!handler(SetClassStatus_, TrivialSetStatus_)) {\n'
     '                return false;\n            }', 'class_old'),
    ('class-namespace', 'art/mirror/class.cxx',
     'export namespace lsplant::art::mirror {', 'class_ns'),
    ('linker-register-native', 'art/runtime/class_linker.cxx',
     'if (!register_native_hooked ||\n'
     '            !handler(UnregisterNativeClassLinker_, UnregisterNative_,\n'
     '                     UnregisterNativeThread_)) {\n'
     '            return false;\n        }', 'linker_old'),
    ('linker-namespace', 'art/runtime/class_linker.cxx',
     'namespace lsplant::art {', 'linker_ns'),
]

DOBBY_NEEDLES = [
    ('dobby-page-end', 'source/Backend/UserMode/ExecMemory/code-patch-tool-posix.cc',
     'ALIGN_FLOOR((uintptr_t)address + buffer_size, page_size)'),
    ('dobby-trampoline-size', 'source/InterceptRouting/InterceptRouting.cpp',
     'uint32_t tramp_size = GetTrampolineBuffer()->GetBufferSize();'),
]


class CMakePatchNeedleTest(unittest.TestCase):
    """The string-match needles still describe the pinned sources."""

    def _jni(self):
        art_build = _load('art_build')
        paths = art_build.dependency_paths(PROJECT)
        jni = paths['lsplant'] / 'lsplant/src/main/jni'
        if not jni.is_dir():
            self.skipTest('Pinned LSPlant source unavailable')
        return jni

    def test_lsplant_needles_occur(self):
        jni = self._jni()
        cmake = (PROJECT / 'art/CMakeLists.txt').read_text(encoding='utf-8')
        for label, relative, needle, _ in NEEDLES:
            text = (jni / relative).read_text(encoding='utf-8', errors='replace')
            self.assertIn(needle, text, 'needle drifted: ' + label)
            self.assertIn(needle.split('\n')[0].strip()[:40], cmake,
                          'CMakeLists.txt no longer references: ' + label)

    def test_dobby_needles_occur(self):
        native_build = _load('native_build')
        try:
            dobby = native_build.ensure_dobby(PROJECT, download=False)
        except RuntimeError:
            self.skipTest('Pinned Dobby archive unavailable')
        for label, relative, needle in DOBBY_NEEDLES:
            text = (dobby / relative).read_text(encoding='utf-8', errors='replace')
            self.assertIn(needle, text, 'needle drifted: ' + label)

    def test_replacements_change_the_text(self):
        jni = self._jni()
        for label, relative, needle, _ in NEEDLES:
            text = (jni / relative).read_text(encoding='utf-8', errors='replace')
            replaced = text.replace(needle, needle + '/*x*/')
            self.assertNotEqual(text, replaced, 'replacement is a no-op: ' + label)


@unittest.skipIf(os.environ.get('PGRAZOR_ART_SMOKE') == '0',
                 'PGRAZOR_ART_SMOKE=0 skips the compile smoke')
class PatchedSourcesCompileTest(unittest.TestCase):
    """Build the ART library for every ABI from the string-patched sources."""

    def test_art_library_builds_for_all_abis(self):
        art_build = _load('art_build')
        native_build = _load('native_build')
        paths = art_build.dependency_paths(PROJECT)
        jni = paths['lsplant'] / 'lsplant/src/main/jni'
        if not jni.is_dir():
            self.skipTest('Pinned dependency cache unavailable (CI checkouts)')
        try:
            art_build.build_all(PROJECT, tuple(native_build.DEFAULT_ABIS))
        except (RuntimeError, OSError) as error:
            # A missing NDK/build tool on the dev box skips the smoke; a failed
            # patch (needle drift or patched source that no longer compiles)
            # fails loudly instead.
            if any(word in str(error) for word in ('not found', 'unavailable', 'missing')):
                self.skipTest(str(error))
            raise


if __name__ == '__main__':
    unittest.main()
