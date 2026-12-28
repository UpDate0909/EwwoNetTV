param(
    [string]$NdkVersion = "27.0.12077973",
    [string]$KeystoreProps = "$env:USERPROFILE\.ewwo-keys\keystore.properties",
    [string]$InitScript = ""
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    if (-not $env:JAVA_HOME -and (Test-Path "$env:USERPROFILE\tools\jdk-21")) {
        $env:JAVA_HOME = "$env:USERPROFILE\tools\jdk-21"
    }
    if (-not $env:ANDROID_HOME -and (Test-Path "C:\android-sdk")) {
        $env:ANDROID_HOME = "C:\android-sdk"
        $env:ANDROID_SDK_ROOT = "C:\android-sdk"
    }
    $ver = (Get-Content "$root\VERSION" -Raw).Trim()
    $cachedGradle = Get-ChildItem (Join-Path $env:USERPROFILE '.gradle\wrapper\dists') -Recurse -Filter 'gradle.bat' -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
    $gradleExe = if ($cachedGradle) { $cachedGradle.FullName } else { "$root\gradlew.bat" }
    $argsList = @("--no-daemon", "--offline", "-PndkVersion=$NdkVersion", "-PkeystoreProps=$KeystoreProps", "testDebugUnitTest", "assembleRelease", "-x", "lintVitalRelease", "-x", "lintVitalAnalyzeRelease")
    if ($InitScript -and (Test-Path $InitScript)) {
        $argsList = @("--no-daemon", "--offline", "--init-script", $InitScript, "-PndkVersion=$NdkVersion", "-PkeystoreProps=$KeystoreProps", "testDebugUnitTest", "assembleRelease", "-x", "lintVitalRelease", "-x", "lintVitalAnalyzeRelease")
    }
    & $gradleExe @argsList
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    New-Item -ItemType Directory -Force -Path "$root\dist" | Out-Null
    $out = "$root\dist\EwwoNetTV_v$ver.apk"
    Copy-Item -Force "$root\app\build\outputs\apk\release\app-release.apk" $out
    Write-Host "BUILT: $out"
} finally {
    Pop-Location
}
