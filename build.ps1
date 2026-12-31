# Builds out\app\outputs\apk\release\app-release.apk
# With -Release it also saves the APK as "App Dual <version>.apk" and never overwrites an earlier version.
# Raise versionCode and versionName in app\build.gradle before each release.
param([switch]$Release)
if (-not $env:JAVA_HOME -or -not (Test-Path -LiteralPath "$env:JAVA_HOME\bin\java.exe")) {
    $studio = (Get-ItemProperty 'HKLM:\SOFTWARE\Android Studio' -ErrorAction SilentlyContinue).Path
    $jdk = @("$studio\jbr", "$env:ProgramFiles\Android\Android Studio\jbr", 'Q:\android\jbr') |
        Where-Object { Test-Path -LiteralPath "$_\bin\java.exe" } | Select-Object -First 1
    if (-not $jdk) { Write-Error 'No JDK found. Install Android Studio or set JAVA_HOME.'; exit 1 }
    $env:JAVA_HOME = $jdk
}
$sock = Join-Path $PSScriptRoot 'out\t'
New-Item -ItemType Directory -Force $sock | Out-Null
# Java cannot open its loopback socket in this PC's TEMP folder, so point it here.
$env:JAVA_TOOL_OPTIONS = "`"-Djdk.net.unixdomain.tmpdir=$sock`""
Push-Location $PSScriptRoot
.\gradlew.bat :app:assembleRelease :testapp:assembleDebug --parallel --console=plain -q
$code = $LASTEXITCODE
Pop-Location
if ($Release -and $code -eq 0) {
    $version = [regex]::Match((Get-Content "$PSScriptRoot\app\build.gradle" -Raw), "versionName = '([^']+)'").Groups[1].Value
    $target = Join-Path $PSScriptRoot "App Dual $version.apk"
    if (Test-Path -LiteralPath $target) { Write-Error "Version $version is already saved. Raise the version in app\build.gradle."; exit 1 }
    Copy-Item "$PSScriptRoot\out\app\outputs\apk\release\app-release.apk" $target
    "Saved: $target"
}
exit $code