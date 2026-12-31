"""Compile selected isolated native tests; optionally run on an explicit ADB device.

Never installs an APK, starts the game, or attaches to its process. The caller
must build/review the native core separately before running a harness against it.
"""
import argparse
import datetime
import json
import platform
import re
import subprocess
from pathlib import Path

import native_build


def main(argv=None):
    root = Path(__file__).resolve().parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('tests', nargs='+', help='Native test stem, e.g. map_tap or buddy_feeding')
    parser.add_argument('--abi', choices=native_build.DEFAULT_ABIS, default='x86_64')
    parser.add_argument('--serial', help='Explicit device serial; omitted means compile only')
    parser.add_argument('--adb', default='adb')
    parser.add_argument('--library', type=Path, help='Reviewed core to test; defaults to native build output')
    args = parser.parse_args(argv)
    sources = []
    for name in args.tests:
        if not re.fullmatch(r'[a-z][a-z0-9_]*', name):
            parser.error('Invalid test stem: ' + name)
        source = root / 'native' / (name + '_test.cpp')
        if name in ('event_collector',):
            source = root / 'native/events' / (name + '_test.cpp')
        if not source.is_file():
            parser.error('No harness source: ' + str(source))
        sources.append(source)
    ndk, revision = native_build.resolve_ndk(root)
    host = {'Windows': 'windows-x86_64', 'Linux': 'linux-x86_64', 'Darwin': 'darwin-x86_64'}[platform.system()]
    triple = 'aarch64-linux-android' if args.abi == 'arm64-v8a' else 'x86_64-linux-android'
    compiler = ndk / 'toolchains/llvm/prebuilt' / host / 'bin' / (
        triple + str(native_build.API_LEVEL) + '-clang++' + ('.cmd' if platform.system() == 'Windows' else ''))
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%d-%H%M%S-%f') + '-' + args.abi
    output = root / 'build/native/harness' / stamp
    output.mkdir(parents=True)
    receipt = {'abi': args.abi, 'ndk': revision, 'serial': args.serial, 'tests': [], 'success': False}

    def run(command):
        result = subprocess.run([str(x) for x in command], capture_output=True, text=True, timeout=90)
        if result.returncode:
            raise RuntimeError('Command failed (exit ' + str(result.returncode) + '): ' + str(command[0]) + '\n' + result.stdout + result.stderr)
        return result.stdout + result.stderr

    try:
        library = (args.library or root / 'build/native/out' / args.abi / native_build.OUTPUT_SONAME).resolve()
        remote = '/data/local/tmp/pgrazor-harness-' + stamp
        adb = [args.adb, '-s', args.serial] if args.serial else None
        if adb:
            # MuMu may report aarch64 through uname even with an x86_64 host
            # linker. Check the ELF itself rather than an advertised guest ABI.
            header = bytes(int(x) for x in run(adb + [
                'shell', 'od', '-An', '-tu1', '-N20', '/system/bin/linker64']).split())
            if len(header) != 20 or header[:6] != b'\x7fELF\x02\x01':
                raise RuntimeError('Cannot identify the device native linker ABI')
            machine = int.from_bytes(header[18:20], 'little')
            expected = {'arm64-v8a': 183, 'x86_64': 62}[args.abi]
            if machine != expected:
                raise RuntimeError('Harness ABI does not match device linker: ' + str(machine))
            receipt['device_elf_machine'] = machine
            native_build.validate_library(library, args.abi, ndk)
            receipt['library'] = str(library)
            receipt['library_sha256'] = native_build.sha256(library)
            run(adb + ['shell', 'mkdir', '-p', remote])
            run(adb + ['push', library, remote + '/core.so'])
        for source in sources:
            executable = output / source.stem
            entry = {'source': str(source.relative_to(root)), 'source_sha256': native_build.sha256(source)}
            receipt['tests'].append(entry)
            extra_flags = []
            if source.stem.startswith('safari_') or source.stem == 'catch_chance_runtime_test':
                entry['safari_policy_sha256'] = native_build.sha256(root/'native/safari_ball_policy.h')
            if source.stem == 'safari_vgp_actions_test':
                entry['included_source_sha256'] = native_build.sha256(root/'native/vgp_actions.cpp')
                entry['fixture_base_sha256'] = native_build.sha256(root/'native/vgp_actions_test.cpp')
            if source.stem in ('safari_always_hit_test','safari_throws_test','raid_premium_throws_test'):
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-I'+str(vendor/'include'), '-llog']
                entry['included_source_sha256'] = native_build.sha256(root/'native'/('always_hit.cpp' if source.stem=='safari_always_hit_test' else 'throws.cpp'))
            if source.stem in ('runtime_bootstrap_namespace_test', 'runtime_loader_live_test'):
                entry['included_source_sha256'] = native_build.sha256(root/'native/runtime_bootstrap.cpp')
            if source.stem == 'unity_scheduler_diag_test':
                if args.abi != 'x86_64':
                    raise RuntimeError('unity_scheduler_diag uses an x86_64 hook seam; ARM veneer execution is covered by unity_scheduler')
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-fexceptions', '-I'+str(vendor/'include')]
                entry['included_source_sha256'] = native_build.sha256(root/'native/unity_scheduler.cpp')
            if source.stem in ('auto_throw_controller_test','auto_raid_runtime_test','throws_test'):
                entry['auto_throw_values_sha256'] = native_build.sha256(root/'native/auto_throw_values.h')
            if source.stem == 'auto_throw_controller_test':
                extra_flags = ['-fexceptions']
                entry['included_source_sha256'] = native_build.sha256(root/'native/auto_throw_controller.inc')
            if source.stem == 'raid_premium_berries_test':
                extra_flags = [root/'native/encounter_berries.cpp']
                entry['included_source_sha256'] = native_build.sha256(root/'native/encounter_berries_test.cpp')
                entry['berry_controller_sha256'] = native_build.sha256(extra_flags[0])
            if source.stem == 'map_auto_throw_controller_test':
                extra_flags = ['-fexceptions']
                entry['included_source_sha256'] = native_build.sha256(root/'native/map_auto_throw_controller.inc')
                entry['safari_policy_sha256'] = native_build.sha256(root/'native/safari_ball_policy.h')
            if source.stem == 'research_runtime_test':
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-rdynamic', '-fexceptions', '-I'+str(vendor/'include')]
                entry['included_source_sha256'] = native_build.sha256(root/'native/research.cpp')
            if source.stem == 'friends_test':
                extra_flags = ['-rdynamic', '-fexceptions']
                entry['included_source_sha256'] = native_build.sha256(root/'native/friends.cpp')
            if source.stem == 'storage_iv_refresh_test':
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-rdynamic', '-fexceptions', '-I'+str(vendor/'include')]
                entry['included_source_sha256'] = native_build.sha256(root/'native/storage_iv.cpp')
            if source.stem == 'gift_batch_test':
                extra_flags = ['-rdynamic', '-fexceptions']
                entry['included_source_sha256'] = native_build.sha256(root/'native/gift_batch.cpp')
            if source.stem in ('auto_rocket_policy_test', 'auto_rocket_runtime_test'):
                names = ['auto_rocket_policy.h']
                if source.stem == 'auto_rocket_runtime_test':
                    extra_flags = ['-rdynamic', '-fexceptions']
                    names += ['scene_cache.h', 'smart_battle_party.h', 'auto_rocket.h']
                    entry['included_source_sha256'] = native_build.sha256(root/'native/auto_rocket.cpp')
                entry['included_contract_sha256'] = {name: native_build.sha256(root/'native'/name) for name in names}
            if source.stem in ('stamp_rally_policy_test', 'stamp_rally_runtime_test'):
                entry['included_contract_sha256'] = {'stamp_rally_policy.h': native_build.sha256(root/'native/stamp_rally_policy.h')}
                if source.stem == 'stamp_rally_runtime_test':
                    extra_flags = ['-rdynamic', '-fexceptions']
                    entry['included_source_sha256'] = native_build.sha256(root/'native/stamp_rally.cpp')
            if source.stem in ('auto_raid_runtime_test','evolve_transfer_runtime_test','batch_evolution_runtime_test','gym_repeat_runtime_test','heal_runtime_test','pokedex_runtime_test'):
                extra_flags = ['-fexceptions','-llog']
                entry['included_source_sha256'] = native_build.sha256(root/'native'/source.name.replace('_runtime_test.cpp','.cpp'))
            if source.stem in ('auto_raid_runtime_test','auto_raid_policy_test'):
                names=['auto_raid_policy.h']
                if source.stem=='auto_raid_runtime_test': names+=['auto_raid_game_map.inc','auto_raid_game_catch.inc','auto_throw_game.inc','auto_throw_controller.inc','managed_helpers.inc','catch_helpers.inc','safari_ball_policy.h']
                entry['included_contract_sha256']={name:native_build.sha256(root/'native'/name) for name in names}
            if source.stem == 'gym_repeat_runtime_test':
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags += ['-I'+str(vendor/'include')]
            if source.stem in ('gym_automation_test', 'gym_runtime_test', 'remote_gym_runtime_test'):
                policy = root / 'native/gym_automation.cpp'
                extra_flags = [policy, '-fexceptions', '-rdynamic', '-llog']
                entry['owner_sha256'] = native_build.sha256(policy)
            if source.stem == 'auto_gym_runtime_test':
                policy = root / 'native/gym_automation.cpp'
                extra_flags = [policy, '-fexceptions', '-ffunction-sections', '-fdata-sections', '-Wl,--gc-sections']
                entry['included_source_sha256'] = native_build.sha256(root/'native/auto_gym.cpp')
                entry['owner_sha256'] = native_build.sha256(policy)
            if source.stem in ('max_orbs_test', 'catch_chance_runtime_test'):
                extra_flags = ['-fexceptions']
                entry['included_source_sha256'] = native_build.sha256(root/'native'/('catch_chance.cpp' if source.stem=='catch_chance_runtime_test' else 'max_orbs.cpp'))
            if source.stem == 'cutscene_skip_test':
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-fexceptions', '-I'+str(vendor/'include')]
                entry['included_source_sha256'] = native_build.sha256(root/'native/cutscene_skip.cpp')
            if source.stem == 'smart_catch_test':
                owner = root / 'native/smart_catch.cpp'
                extra_flags = [owner]
                entry['owner_sha256'] = native_build.sha256(owner)
            if source.stem == 'smart_catch_controller_test':
                controller = root / 'native/vgp_controller.cpp'
                extra_flags = [controller, '-llog']
                entry['controller_sha256'] = native_build.sha256(controller)
                entry['fixture_base_sha256'] = native_build.sha256(root / 'native/vgp_controller_test.cpp')
            if source.stem in ('event_collector_test', 'profile_scroll_test', 'menu_visibility_test'):
                vendor = native_build.ensure_dobby(root, download=False)
                extra_flags = ['-fexceptions', '-I'+str(vendor/'include'), '-llog']
                entry['included_source_sha256'] = native_build.sha256(source.with_name(source.stem.removesuffix('_test')+'.cpp'))
            if source.stem in ('runtime_host_flow_test', 'buddy_emotion_runtime_test'):
                extra_flags = ['-llog']
            if source.stem == 'code_patch_boundary_test':
                vendor = native_build.ensure_dobby(root, download=False)
                dobby = root / 'build/native/build' / args.abi / 'dobby/libdobby.a'
                extra_flags = ['-I'+str(vendor/'include'), dobby, '-llog']
                entry['dobby_sha256'] = native_build.sha256(dobby)
            if source.stem == 'hook_engine_near_test':
                vendor = native_build.ensure_dobby(root, download=False)
                dobby = root / 'build/native/build' / args.abi / 'dobby/libdobby.a'
                hook_engine = root / 'native/hook_engine.cpp'
                extra_flags = [hook_engine, '-I'+str(vendor/'include'), dobby, '-llog']
                entry['dobby_sha256'] = native_build.sha256(dobby)
                entry['hook_engine_sha256'] = native_build.sha256(hook_engine)
            if source.stem in ('catch_observers_interaction_test', 'spin_camera_interaction_test', 'quick_spin_interaction_test'):
                vendor = native_build.ensure_dobby(root, download=False)
                dobby = root / 'build/native/build' / args.abi / 'dobby/libdobby.a'
                owner = root / 'native' / (source.stem.removesuffix('_interaction_test') + '.cpp')
                hook_engine = root / 'native/hook_engine.cpp'
                extra_flags = [owner, hook_engine, '-fexceptions', '-I'+str(vendor/'include'), dobby, '-llog']
                entry['dobby_sha256'] = native_build.sha256(dobby)
                entry['owner_sha256'] = native_build.sha256(owner)
                entry['hook_engine_sha256'] = native_build.sha256(hook_engine)
                entry['observer_header_sha256'] = native_build.sha256(root/'native/interaction_observer.h')
            if source.stem in ('shared_host_flow_test', 'camera_host_test', 'interaction_host_test', 'encounter_host_test'):
                vendor = native_build.ensure_dobby(root, download=False)
                dobby = root / 'build/native/build' / args.abi / 'dobby/libdobby.a'
                if not dobby.is_file():
                    raise RuntimeError('Build the matching native core before host flow fixtures')
                extra_flags = ['-fexceptions', '-I'+str(vendor/'include'), dobby, '-llog']
                entry['dobby_sha256'] = native_build.sha256(dobby)
                if source.stem == 'encounter_host_test':
                    dependencies = ('hook_engine.cpp', 'throws.cpp', 'auto_raid.cpp', 'map_catch.cpp', 'trade.cpp', 'incense_guard.cpp', 'gift_batch.cpp', 'friends.cpp', 'dailies.cpp', 'remote_gym.cpp', 'onboarding.cpp',
                                    'gym_runtime.cpp', 'gym_automation.cpp', 'batch_evolution.cpp', 'evolve_transfer.cpp', 'pokedex.cpp',
                                    'buddy_emotion.cpp', 'profile_scroll.cpp', 'menu_visibility.cpp', 'vgp_controller.cpp', 'smart_catch.cpp',
                                    'smart_catch_binding.cpp', 'vgp_discovery.cpp', 'research.cpp', 'session_stats.cpp', 'scene_cache.cpp', 'route_gift.cpp', 'storage_iv.cpp',
                                    'ar_values.cpp', 'ar_throw.cpp', 'catch_chance.cpp', 'cutscene_skip.cpp', 'catch_presentation.cpp', 'rocket_swap.cpp', 'smart_battle.cpp', 'rocket_combat.cpp', 'heal.cpp', 'auto_boost.cpp', 'egg_preview.cpp', 'trainer_level.cpp', 'auto_rocket.cpp', 'auto_max.cpp', 'auto_gym.cpp', 'stamp_rally.cpp', 'radius_spin.cpp', 'shundo.cpp', 'shiny_scan.cpp', 'nearby_snapshot.cpp', 'battery.cpp', 'pokemon_dump.cpp', 'conceal_username.cpp', 'bulk_transfer.cpp', 'hatch_transfer.cpp')
                    extra_flags[:0] = [root/'native'/name for name in dependencies]
                    entry['linked_sources_sha256'] = {name: native_build.sha256(root/'native'/name)
                                                     for name in dependencies}
                host_name = {'shared_host_flow_test':'shared_host.cpp','camera_host_test':'camera_host.cpp','interaction_host_test':'interaction_host.cpp','encounter_host_test':'encounter_host.cpp'}[source.stem]
                entry['included_host_sha256'] = native_build.sha256(root/'native'/host_name)
            entry['compile_output'] = run([compiler, '-O2', '-std=c++17', '-static-libstdc++', source, *extra_flags, '-ldl', '-o', executable])
            entry['executable_sha256'] = native_build.sha256(executable)
            if adb:
                target = remote + '/' + source.stem
                run(adb + ['push', executable, target])
                run(adb + ['shell', 'chmod', '700', target])
                if source.stem == 'unity_scheduler_diag_test':
                    entry['run_output'] = ''.join(run(adb + ['shell', target, str(scenario)]) for scenario in range(5))
                else:
                    entry['run_output'] = run(adb + ['shell', target, remote + '/core.so'])
                print(entry['run_output'].strip())
            else:
                print('Compiled ' + source.stem + ' (' + args.abi + ')')
        receipt['success'] = True
    except (OSError, RuntimeError, subprocess.TimeoutExpired) as error:
        receipt['error'] = str(error)
        print(str(error))
    finally:
        path = output / 'receipt.json'
        path.write_text(json.dumps(receipt, indent=2) + '\n', encoding='utf-8')
        print('Receipt: ' + str(path))
    return 0 if receipt['success'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
