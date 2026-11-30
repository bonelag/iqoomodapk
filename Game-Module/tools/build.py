"""Gradle + Compose Miuix build with offline unit, APK, and target DEX verification."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]


def run(args, env=None):
    subprocess.run([str(a) for a in args], cwd=ROOT, env=env, check=True)


def find_gradle():
    for name in ('gradlew.bat', 'gradlew'):
        candidate = ROOT / name
        if candidate.exists():
            return candidate
    dists = Path.home() / '.gradle/wrapper/dists'
    if dists.exists():
        for pref in ('gradle-9.7.1-bin', 'gradle-9.5.0-bin'):
            matches = list((dists / pref).rglob('gradle.bat')) if (dists / pref).exists() else []
            if matches:
                return matches[0]
        matches = sorted(dists.rglob('gradle.bat'))
        if matches:
            return matches[-1]
    which = shutil.which('gradle')
    if which:
        return Path(which)
    raise SystemExit('Gradle distribution not found. Install Gradle 9.5+ or add gradlew.')


def read_version():
    text = (ROOT / 'app/build.gradle.kts').read_text(encoding='utf-8')
    m = re.search(r'versionName\s*=\s*"([^"]+)"', text)
    if not m:
        raise SystemExit('versionName not found in app/build.gradle.kts')
    return m.group(1)


def main():
    version = read_version()
    default_jdk = os.environ.get('JAVA_HOME', 'F:/Reserve_Engineer/jdk-21')
    parser = argparse.ArgumentParser()
    parser.add_argument('--sdk', type=Path, default=Path(os.environ.get('ANDROID_HOME', 'D:/Code/REMOTE_DESKTOP/android')))
    parser.add_argument('--java-home', type=Path, default=Path(default_jdk))
    parser.add_argument('--offline', action='store_true')
    args = parser.parse_args()
    sdk, jdk = args.sdk.resolve(), args.java_home.resolve()
    bt = sdk / 'build-tools/35.0.1'
    if not bt.exists():
        bt = sorted((sdk / 'build-tools').iterdir())[-1]
    api = ROOT / 'vendor/xposed-api-82.jar'
    if not api.exists():
        candidates = list((Path.home() / '.gradle/caches/modules-2/files-2.1/de.robv.android.xposed/api/82').glob('*/api-82.jar'))
        if len(candidates) != 1:
            raise SystemExit('Supply vendor/xposed-api-82.jar from https://api.xposed.info/ (compile-only).')
        shutil.copyfile(candidates[0], api)
    api_hash = hashlib.sha256(api.read_bytes()).hexdigest()
    trust = ROOT / 'vendor/SHA256SUMS'
    if trust.exists() and trust.read_text().split()[0] != api_hash:
        raise SystemExit('Xposed API digest differs from vendor/SHA256SUMS')

    for d in (ROOT / 'dist', ROOT / '.local'):
        d.mkdir(parents=True, exist_ok=True)
    java, javac = jdk / 'bin/java.exe', jdk / 'bin/javac.exe'
    key = ROOT / '.local/development.jks'
    if not key.exists():
        run([jdk / 'bin/keytool.exe', '-genkeypair', '-keystore', key, '-storepass', 'android',
             '-keypass', 'android', '-alias', 'development', '-keyalg', 'RSA', '-keysize', '3072',
             '-validity', '10000', '-dname', 'CN=Vivo Game Unlock Development'])

    # Standalone contract tests (fast, zero Android dependency)
    testclasses = ROOT / 'build/unit-tests'
    if testclasses.exists():
        shutil.rmtree(testclasses)
    testclasses.mkdir(parents=True, exist_ok=True)
    run([javac, '-encoding', 'UTF-8', '-d', testclasses,
         ROOT / 'app/src/main/java/io/github/vivogameunlock/Policy.java', ROOT / 'tests/PolicyTest.java',
         ROOT / 'app/src/main/java/io/github/vivogameunlock/ConfigContract.java', ROOT / 'tests/ConfigContractTest.java'])
    run([java, '-cp', testclasses, 'PolicyTest'])
    run([java, '-cp', testclasses, 'ConfigContractTest'])

    # Gradle release build (Kotlin + Jetpack Compose + Miuix + R8)
    gradle = find_gradle()
    env = os.environ.copy()
    env['ANDROID_HOME'] = str(sdk)
    env['ANDROID_SDK_ROOT'] = str(sdk)
    env['JAVA_HOME'] = str(jdk)
    cmd = [gradle, ':app:assembleRelease', '--console=plain']
    if args.offline:
        cmd.append('--offline')
    run(cmd, env=env)

    built_apk = ROOT / 'app/build/outputs/apk/release/app-release.apk'
    if not built_apk.exists():
        raise SystemExit(f'Expected Gradle output missing: {built_apk}')
    apk = ROOT / f'dist/VivoGameUnlock-{version}.apk'
    shutil.copyfile(built_apk, apk)

    run([java, '-jar', bt / 'lib/apksigner.jar', 'verify', '--verbose', apk])
    run([bt / 'zipalign.exe', '-c', '4', apk])
    run([sys.executable, ROOT / 'tools/verify_apk.py', apk])

    target_report = None
    has_legacy_targets = (ROOT / 'research/vivo-services.jar').exists() and (ROOT.parent / 'investigation_game_20261021/apks/com.vivo.gamecube/base.apk').exists()
    has_vgu_targets = (ROOT / 'vgu-resources/framework/vivo-services.jar').exists() and (ROOT / 'vgu-resources/apk/com.vivo.gamecube/base.apk').exists()
    if has_legacy_targets or has_vgu_targets:
        run([sys.executable, ROOT / 'tools/verify_targets.py'])
        target_report = 'target-verification.json'

    sha = hashlib.sha256(apk.read_bytes()).hexdigest()
    (ROOT / 'dist/SHA256SUMS').write_text(sha + '  ' + apk.name + '\n')
    result = {
        'artifact': apk.name,
        'sha256': sha,
        'xposed_api_sha256': api_hash,
        'sdk': str(sdk),
        'device_actions': [],
        'runtime_tested': False,
        'target_declarations': target_report,
        'validation': ['PolicyTest', 'ConfigContractTest', 'gradle :app:assembleRelease', 'apksigner verify', 'zipalign check', 'verify_apk'],
    }
    (ROOT / 'dist/build-report.json').write_text(json.dumps(result, indent=2) + '\n')
    with zipfile.ZipFile(ROOT / f'dist/VivoGameUnlock-{version}-source.zip', 'w', compression=zipfile.ZIP_DEFLATED) as z:
        for prefix in ['app/src', 'tools', 'tests', 'vendor']:
            for p in (ROOT / prefix).rglob('*'):
                if p.is_file() and '__pycache__' not in p.parts:
                    z.write(p, p.relative_to(ROOT).as_posix())
        for name in ['README.md', 'build.ps1', '.gitignore', 'settings.gradle.kts', 'build.gradle.kts', 'gradle.properties',
                     'app/build.gradle.kts', 'app/proguard-rules.pro',
                     'research/HOOKS.md', 'research/FIX-0.1.1.md', 'research/FIX-0.1.2.md', 'research/FIX-0.1.3.md', 'research/FIX-0.1.4.md']:
            if (ROOT / name).exists():
                z.write(ROOT / name, name)
    print('APK: ' + str(apk))
    print('SHA256: ' + sha)


if __name__ == '__main__':
    main()
