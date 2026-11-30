param(
    [string]$Sdk = "D:\Code\REMOTE_DESKTOP\android",
    [string]$Java = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (!$Java) { $Java = Split-Path (Split-Path (Get-Command javac).Source) }
$tools = Join-Path $Sdk 'build-tools\35.0.0'
$android = Join-Path $Sdk 'platforms\android-35\android.jar'
function Run([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed: $LASTEXITCODE" }
}
New-Item -ItemType Directory -Force 'build', 'build\classes', 'build\dex', 'build\test', 'dist' | Out-Null
$sources = @(Get-ChildItem 'src' -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
Run "$Java\bin\javac.exe" (@('-encoding', 'UTF-8', '--release', '8', '-classpath', $android, '-d', 'build\classes') + $sources)
Run "$Java\bin\javac.exe" @('-encoding', 'UTF-8', '-d', 'build\test', 'src\vn\rotate\landscapeflip\RotationLogic.java', 'src\vn\rotate\landscapeflip\RotationSession.java', 'tests\RotationLogicTest.java')
Run "$Java\bin\java.exe" @('-cp', 'build\test', 'RotationLogicTest')
Run "$tools\aapt2.exe" @('compile', '--dir', 'res', '-o', 'build\resources.zip')
Run "$tools\aapt2.exe" @('link', '-o', 'build\base.apk', '--manifest', 'AndroidManifest.xml', '-I', $android, 'build\resources.zip')
$classes = @(Get-ChildItem 'build\classes' -Recurse -Filter '*.class' | ForEach-Object { $_.FullName })
$env:JAVA_HOME = $Java
Run "$tools\d8.bat" (@('--lib', $android, '--min-api', '24', '--output', 'build\dex') + $classes)
Copy-Item 'build\base.apk' 'build\unsigned.apk' -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open((Join-Path $PSScriptRoot 'build\unsigned.apk'), 'Update')
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $PSScriptRoot 'build\dex\classes.dex'), 'classes.dex') | Out-Null
} finally { $zip.Dispose() }
Run "$tools\zipalign.exe" @('-f', '4', 'build\unsigned.apk', 'build\aligned.apk')
if (!(Test-Path 'build\local-signing.p12')) {
    Run "$Java\bin\keytool.exe" @('-genkeypair', '-keystore', 'build\local-signing.p12', '-storetype', 'PKCS12', '-storepass', 'android', '-keypass', 'android', '-alias', 'rotate', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000', '-dname', 'CN=Landscape Flip Local Build')
}
Run "$tools\apksigner.bat" @('sign', '--ks', 'build\local-signing.p12', '--ks-pass', 'pass:android', '--out', 'dist\DaoChieuNgang.apk', 'build\aligned.apk')
Run "$tools\apksigner.bat" @('verify', '--verbose', 'dist\DaoChieuNgang.apk')
Get-Item 'dist\DaoChieuNgang.apk' | Select-Object FullName, Length
