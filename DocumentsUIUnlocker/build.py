import os
import shutil
import subprocess
from pathlib import Path
import zipfile

ROOT = Path(__file__).resolve().parent

SDK = Path('D:/Code/REMOTE_DESKTOP/android')
JDK = Path('D:/Code/REMOTE_DESKTOP/android/jdk17')
BUILD_TOOLS = SDK / 'build-tools/35.0.1'
ANDROID_JAR = SDK / 'platforms/android-35/android.jar'
XPOSED_API = (ROOT.parent / 'Game-Module/vendor/xposed-api-82.jar').resolve()
KEYSTORE = (ROOT.parent / 'Game-Module/.local/development.jks').resolve()

JAVAC = JDK / 'bin/javac.exe'
JAVA = JDK / 'bin/java.exe'
D8_JAR = BUILD_TOOLS / 'lib/d8.jar'
AAPT2 = BUILD_TOOLS / 'aapt2.exe'
ZIPALIGN = BUILD_TOOLS / 'zipalign.exe'
APKSIGNER_JAR = BUILD_TOOLS / 'lib/apksigner.jar'

def run(cmd):
    print("RUN:", " ".join(str(c) for c in cmd))
    subprocess.run([str(c) for c in cmd], cwd=ROOT, check=True)

def main():
    build_dir = ROOT / 'build'
    if build_dir.exists():
        shutil.rmtree(build_dir)
    classes_dir = build_dir / 'classes'
    dex_dir = build_dir / 'dex'
    classes_dir.mkdir(parents=True, exist_ok=True)
    dex_dir.mkdir(parents=True, exist_ok=True)

    sources = sorted(list((ROOT / 'app/src/main/java').rglob('*.java')))
    print(f"Compiling {len(sources)} java files...")
    source_args = build_dir / 'sources.args'
    source_args.write_text('\n'.join('"' + str(p).replace('\\', '/') + '"' for p in sources), encoding='utf-8')

    run([
        JAVAC, '-encoding', 'UTF-8', '-source', '8', '-target', '8',
        '-classpath', f"{ANDROID_JAR};{XPOSED_API}",
        '-d', classes_dir,
        f"@{source_args}"
    ])

    module_jar = build_dir / 'module.jar'
    with zipfile.ZipFile(module_jar, 'w') as z:
        for p in classes_dir.rglob('*.class'):
            z.write(p, p.relative_to(classes_dir).as_posix())

    print("Running D8 dexer...")
    run([
        JAVA, '-cp', D8_JAR, 'com.android.tools.r8.D8',
        '--min-api', '30',
        '--lib', ANDROID_JAR,
        '--classpath', XPOSED_API,
        '--output', dex_dir,
        module_jar
    ])

    print("Compiling resources with aapt2...")
    res_zip = build_dir / 'resources.zip'
    run([AAPT2, 'compile', '--dir', ROOT / 'app/src/main/res', '-o', res_zip])

    print("Linking APK with aapt2...")
    unsigned_apk = build_dir / 'unsigned.apk'
    run([
        AAPT2, 'link', '-o', unsigned_apk,
        '--manifest', ROOT / 'app/src/main/AndroidManifest.xml',
        '-I', ANDROID_JAR,
        res_zip
    ])

    with zipfile.ZipFile(unsigned_apk, 'a', compression=zipfile.ZIP_DEFLATED) as z:
        for p in dex_dir.glob('*.dex'):
            z.write(p, p.name)
        assets_dir = ROOT / 'app/src/main/assets'
        for p in assets_dir.rglob('*'):
            if p.is_file():
                z.write(p, 'assets/' + p.relative_to(assets_dir).as_posix())

    aligned_apk = build_dir / 'aligned.apk'
    print("Zipaligning...")
    run([ZIPALIGN, '-p', '-f', '4', unsigned_apk, aligned_apk])

    output_apk = ROOT / 'DocumentsUIUnlocker.apk'
    print("Signing APK...")
    run([
        JAVA, '-jar', APKSIGNER_JAR, 'sign',
        '--v1-signing-enabled', 'true',
        '--v2-signing-enabled', 'true',
        '--v3-signing-enabled', 'true',
        '--ks', KEYSTORE,
        '--ks-key-alias', 'development',
        '--ks-pass', 'pass:android',
        '--key-pass', 'pass:android',
        '--out', output_apk,
        aligned_apk
    ])

    run([JAVA, '-jar', APKSIGNER_JAR, 'verify', '--verbose', output_apk])
    print(f"SUCCESS! Built and signed: {output_apk}")

if __name__ == '__main__':
    main()
