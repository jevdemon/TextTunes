# build-release.ps1
# Builds, aligns, signs and verifies the TextTunes release APK.
# Usage (from the project folder):
#   powershell -ExecutionPolicy Bypass -File .\build-release.ps1
# You'll be asked for the key store password (and key password if different).
# The signing key itself is never stored in this project.

param(
    [string]$KeyStore = "C:\code\keys\texttunes-release.jks",
    [string]$Alias = "texttunes"
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

# Version from app/build.gradle.kts (versionName = "x.y")
$match = Select-String -Path "app\build.gradle.kts" -Pattern 'versionName\s*=\s*"([^"]+)"'
if (-not $match) { throw "Couldn't find versionName in app\build.gradle.kts" }
$version = $match.Matches[0].Groups[1].Value

if (-not (Test-Path $KeyStore)) { throw "Signing key not found: $KeyStore" }

# Newest installed Android build-tools (for zipalign and apksigner)
$btRoot = Join-Path $env:LOCALAPPDATA "Android\Sdk\build-tools"
if (-not (Test-Path $btRoot)) { throw "Android build-tools not found under $btRoot" }
$bt = Get-ChildItem $btRoot -Directory | Sort-Object Name -Descending | Select-Object -First 1
$zipalign = Join-Path $bt.FullName "zipalign.exe"
$apksigner = Join-Path $bt.FullName "apksigner.bat"
Write-Host "Using build-tools $($bt.Name), version $version"

# 1. Build the unsigned release APK
& .\gradlew.bat assembleRelease
if ($LASTEXITCODE -ne 0) { throw "Gradle build failed" }

$outDir = "app\build\outputs\apk\release"
$unsigned = Join-Path $outDir "app-release-unsigned.apk"
if (-not (Test-Path $unsigned)) { throw "Expected $unsigned but it wasn't created" }
$aligned = Join-Path $outDir "aligned.apk"

# 2. Align
& $zipalign -p -f 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

# 3. Sign (prompts for passwords). Output goes next to the project folder so it's never committed.
$final = Join-Path (Split-Path $PSScriptRoot -Parent) "TextTunes-$version.apk"
& $apksigner sign --ks $KeyStore --ks-key-alias $Alias --out $final $aligned
if ($LASTEXITCODE -ne 0) { throw "Signing failed" }

# 4. Verify
& $apksigner verify --verbose $final
if ($LASTEXITCODE -ne 0) { throw "Signature check failed" }

Write-Host ""
Write-Host "Done: $final"