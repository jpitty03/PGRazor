"""Offline build using the installed Android SDK and JDK; no Gradle download."""
from pathlib import Path
import argparse
import re
import os
import shutil
import subprocess
import zipfile
import uuid
import hashlib
import json

ROOT = Path(__file__).resolve().parent

def module_sources():
    value = os.environ.get('PGRAZOR_MODULES')
    if not value:
        return {}
    folder = Path(value).resolve()
    files = {p.relative_to(folder).as_posix(): p for part in ('feeds', 'pvp')
             for p in sorted((folder / part / 'src').rglob('*.java'))}
    required = {'feeds/src/dev/pgrazor/ModuleBindings.java', 'feeds/src/dev/pgrazor/PrivateFeeds.java',
                'pvp/src/dev/pgrazor/PvpPreview.java'}
    if not required.issubset(files):
        raise ValueError('PGRAZOR_MODULES must include feed and PvP implementations')
    return files

def java_sources(root):
    optional = module_sources()
    public = sorted((root/'src').rglob('*.java'))
    if not optional:
        return public
    return [p for p in public if p.name != 'ModuleBindings.java'] + list(optional.values())

def source_fingerprints(root):
    paths = [*sorted((root/'src').rglob('*.java')), root/'VERSION', root/'AndroidManifest.xml']
    result = {p.relative_to(root).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}
    for key, path in module_sources().items():
        result['modules/' + key] = hashlib.sha256(path.read_bytes()).hexdigest()
    return result

def release_version(root):
    version = os.environ.get('PGRAZOR_VERSION', (root/'VERSION').read_text(encoding='utf-8').strip())
    if not re.fullmatch(r'v?[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9.-]+)?', version):
        raise ValueError('Invalid PGRazor version')
    return 'v' + version.removeprefix('v')

def map_icon_assets():
    """Bundled POI marker PNGs plus the Pokemon name table for assets/pgrazor/map-icons.

    Only direct *.png children of assets/map-icons are taken (no recursion/traversal), and the
    archive name is always the bare file name so a crafted source path cannot escape the folder.
    pokemon-names.json (the raid-boss name lookup read by the Java map) is included under the same
    bare-name, no-symlink, stays-inside-the-folder checks. Both preview and nonroot packaging reuse
    this helper, so the name table reaches the APK at assets/pgrazor/map-icons/pokemon-names.json.
    """
    source = ROOT / 'assets/map-icons'
    icons = {}
    if source.is_dir():
        for path in sorted(source.glob('*.png')):
            if path.is_symlink() or not path.resolve().is_relative_to(source.resolve()):
                raise ValueError("Map icon escapes asset directory")
            if path.is_file():
                icons.setdefault(path.name, path)
        names = source / 'pokemon-names.json'
        if names.is_file() and not names.is_symlink() and names.resolve().is_relative_to(source.resolve()):
            icons.setdefault(names.name, names)
    return icons

def feed_icon_assets():
    """Only numeric base-species PNGs under the bundled feed sprite directory."""
    source = ROOT / 'assets/feed-icons/pokemon'
    icons = {}
    for path in sorted(source.glob('*.png')):
        if not path.stem.isascii() or not path.stem.isdecimal():
            continue
        if path.is_symlink() or not path.resolve().is_relative_to(source.resolve()):
            raise ValueError('Feed icon escapes asset directory')
        if path.is_file():
            icons[path.name] = path
    return icons

SDK = Path(os.environ.get('ANDROID_HOME', str(Path(os.environ.get('LOCALAPPDATA', str(Path.home()))) / 'Android/Sdk')))
TOOLS = SDK / 'build-tools' / os.environ.get('PGRAZOR_BUILD_TOOLS', '36.1.0')
ANDROID = SDK / 'platforms' / os.environ.get('PGRAZOR_ANDROID_PLATFORM', 'android-36.1') / 'android.jar'
BUILD = ROOT / 'build'

def run(*args):
    subprocess.run([str(a) for a in args], cwd=ROOT, check=True)

def signing_args():
    key = Path(os.environ.get('PGRAZOR_KEYSTORE', str(BUILD/'pgrazor-development.jks')))
    if 'PGRAZOR_KEYSTORE' in os.environ:
        if not key.is_file() or not os.environ.get('PGRAZOR_KEY_ALIAS') or not os.environ.get('PGRAZOR_STORE_PASSWORD') or not os.environ.get('PGRAZOR_KEY_PASSWORD'):
            raise RuntimeError('Configured signing key, alias or password environment variables are missing')
    else:
        os.environ.setdefault('PGRAZOR_STORE_PASSWORD','android')
        os.environ.setdefault('PGRAZOR_KEY_PASSWORD','android')
        if not key.exists():
            run('keytool','-genkeypair','-keystore',key,'-storepass:env','PGRAZOR_STORE_PASSWORD','-keypass:env','PGRAZOR_KEY_PASSWORD','-alias','pgrazor','-keyalg','RSA','-keysize','2048','-validity','3650','-dname','CN=PGRazor Local Development')
    return ['--ks',key,'--ks-pass','env:PGRAZOR_STORE_PASSWORD','--key-pass','env:PGRAZOR_KEY_PASSWORD','--ks-key-alias',os.environ.get('PGRAZOR_KEY_ALIAS','pgrazor')]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--test-only', action='store_true', help='Test coordinates and native ABI validation without the Android SDK')
    args = parser.parse_args()
    for folder in ['classes','dex','tests','input']:
        (BUILD / folder).mkdir(parents=True,exist_ok=True)
    (ROOT / 'input').mkdir(exist_ok=True)
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/MotionEngine.java',ROOT/'test/MotionTest.java',ROOT/'src/dev/pgrazor/RuntimeAbi.java',ROOT/'test/RuntimeAbiTest.java',ROOT/'src/dev/pgrazor/MapProjection.java',ROOT/'test/MapProjectionTest.java')
    run('java','-cp',BUILD/'tests','MotionTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/MotionEngine.java',ROOT/'test/IdleWalkTest.java')
    run('java','-cp',BUILD/'tests','IdleWalkTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/MotionEngine.java',ROOT/'src/dev/pgrazor/AutoWalkPlanner.java',ROOT/'test/AutoWalkTest.java')
    run('java','-cp',BUILD/'tests','AutoWalkTest')
    run('java','-cp',BUILD/'tests','RuntimeAbiTest')
    run('java','-cp',BUILD/'tests','MapProjectionTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/MotionEngine.java',ROOT/'src/dev/pgrazor/LocationState.java',ROOT/'test/LocationStateTest.java')
    run('java','-cp',BUILD/'tests','LocationStateTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/CameraSteering.java',ROOT/'test/CameraSteeringTest.java')
    run('java','-cp',BUILD/'tests','CameraSteeringTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/CameraSteering.java',ROOT/'src/dev/pgrazor/CameraHeadingState.java',ROOT/'test/CameraHeadingStateTest.java')
    run('java','-cp',BUILD/'tests','CameraHeadingStateTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/MotionEngine.java',ROOT/'src/dev/pgrazor/ShundoWalk.java',ROOT/'src/dev/pgrazor/ShundoPacing.java',ROOT/'src/dev/pgrazor/SniperSharing.java',ROOT/'test/ShundoPacingTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.ShundoPacingTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/VerifiedExport.java',ROOT/'test/VerifiedExportTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.VerifiedExportTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/TimeZoneLookup.java',ROOT/'src/dev/pgrazor/LocalTimeClock.java',ROOT/'src/dev/pgrazor/DailyProgress.java',ROOT/'test/DailyProgressTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.DailyProgressTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/PokemonCategories.java',ROOT/'src/dev/pgrazor/ShundoSpeciesFilter.java',ROOT/'test/ShundoSpeciesFilterTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.ShundoSpeciesFilterTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/FeedSpots.java',ROOT/'test/FeedSpotsTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.FeedSpotsTest')
    run('javac','-encoding','UTF-8','-d',BUILD/'tests',ROOT/'src/dev/pgrazor/UpdateRules.java',ROOT/'test/UpdateRulesTest.java')
    run('java','-cp',BUILD/'tests','dev.pgrazor.UpdateRulesTest')
    if args.test_only: return
    version = release_version(ROOT)
    # Fresh outputs prevent a failed compiler from silently reusing old classes.
    classes=BUILD/('compile-'+uuid.uuid4().hex[:12]); classes.mkdir()
    version_source = classes/'BuildVersion.java'
    version_source.write_text('package dev.pgrazor; final class BuildVersion { static final String NAME = "' + version + '"; }\n', encoding='utf-8')
    command = ['javac','-encoding','UTF-8','-source','8','-target','8','-classpath',ANDROID,'-d',classes,version_source,*java_sources(ROOT)]
    if os.environ.get('GITHUB_ACTIONS') and os.environ.get('PGRAZOR_MODULES'):
        # Public job logs must not contain private source snippets or the compiler's file list.
        if subprocess.run(command, cwd=ROOT, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode:
            raise RuntimeError('Controls compilation failed. Reproduce with the pinned modules locally.')
    else:
        run(*command)
    if module_sources():
        for name in ('PrivateFeeds', 'PvpPreview'):
            if not (classes / f'dev/pgrazor/{name}.class').is_file():
                raise RuntimeError('Missing compiled optional module')
    for name in ['PreviewActivity','BootstrapProvider','LogActivity','LogExport','Control','Pad','MotionEngine','RuntimeAbi','MapProjection','WorldMapDialog','SavedPlaces','LocationState','CameraSteering','CameraHeadingState']:
        if not (classes/f'dev/pgrazor/{name}.class').is_file():
            raise RuntimeError(f'Android compilation produced no {name} class. Check SDK access and javac output above.')
    run('javac','-encoding','UTF-8','-classpath',str(ANDROID)+os.pathsep+str(classes),'-d',BUILD/'tests',ROOT/'src/dev/pgrazor/SavedPlaces.java',ROOT/'test/SavedPlacesValidationTest.java')
    run('java','-cp',BUILD/'tests','SavedPlacesValidationTest')
    jar = BUILD/'controls.jar'
    with zipfile.ZipFile(jar,'w',zipfile.ZIP_DEFLATED) as out:
        for path in classes.rglob('*.class'): out.write(path,path.relative_to(classes).as_posix())
    run(TOOLS/'d8.bat','--min-api','28','--lib',ANDROID,'--output',BUILD/'dex',jar)
    unsigned=BUILD/'preview-unsigned.apk'
    run(TOOLS/'aapt.exe','package','-f','-M',ROOT/'AndroidManifest.xml','-I',ANDROID,'-F',unsigned)
    with zipfile.ZipFile(unsigned,'a',zipfile.ZIP_DEFLATED) as out:
        out.write(BUILD/'dex/classes.dex','classes.dex')
        for name,path in map_icon_assets().items(): out.write(path,'assets/pgrazor/map-icons/'+name)
        for name,path in feed_icon_assets().items(): out.write(path,'assets/pgrazor/feed-icons/pokemon/'+name)
    run(TOOLS/'zipalign.exe','-f','4',unsigned,BUILD/'preview-aligned.apk')
    apk=BUILD/'pgrazor-preview.apk'
    run(TOOLS/'apksigner.bat','sign',*signing_args(),'--out',apk,BUILD/'preview-aligned.apk')
    run(TOOLS/'apksigner.bat','verify',apk)
    shutil.copyfile(BUILD/'dex/classes.dex',BUILD/'pgrazor.dex')
    fingerprints=source_fingerprints(ROOT)
    (BUILD/'build-state.json').write_text(json.dumps({'version':version,'sources':fingerprints,'dex_sha256':hashlib.sha256((BUILD/'pgrazor.dex').read_bytes()).hexdigest()},indent=2),encoding='utf-8')
    print('Built:',apk)

if __name__=='__main__': main()
