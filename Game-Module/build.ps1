param(
    [string]$Sdk = 'D:/Code/REMOTE_DESKTOP/android',
    [string]$JavaHome = 'F:/Reserve_Engineer/jdk-21'
)
$ErrorActionPreference = 'Stop'
& python "$PSScriptRoot/tools/build.py" --sdk $Sdk --java-home $JavaHome
if ($LASTEXITCODE -ne 0) { throw "Build failed: $LASTEXITCODE" }
