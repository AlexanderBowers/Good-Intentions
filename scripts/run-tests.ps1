# Runs every test without uninstalling the app (Gradle's connectedAndroidTest would
# uninstall it afterwards and wipe routines, intentions and permission grants).
#
#   .\scripts\run-tests.ps1            unit tests + on-device tests
#   .\scripts\run-tests.ps1 -UnitOnly  unit tests only (no phone needed)
#   .\scripts\run-tests.ps1 -Serial emulator-5554   pick a device when several are connected

param([switch]$UnitOnly, [string]$Serial)
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

if (-not $env:JAVA_HOME) { $env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr" }
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$app = "com.cloudydaygames.goodintentions.debug"   # applicationId + ".debug"
if ($Serial) { $env:ANDROID_SERIAL = $Serial }   # adb uses this device

Write-Host "== Unit tests" -ForegroundColor Cyan
.\gradlew.bat testDebugUnitTest --console=plain -q
if ($LASTEXITCODE -ne 0) { Write-Host "Unit tests FAILED - see app\build\reports\tests\testDebugUnitTest\index.html" -ForegroundColor Red; exit 1 }
Get-ChildItem app\build\test-results\testDebugUnitTest\*.xml | ForEach-Object {
    [xml]$x = Get-Content $_
    "{0,-60} {1,3} tests  {2} failed" -f $x.testsuite.name, $x.testsuite.tests, $x.testsuite.failures
}
if ($UnitOnly) { exit 0 }

Write-Host "== On-device tests" -ForegroundColor Cyan
.\gradlew.bat assembleDebug assembleDebugAndroidTest --console=plain -q
& $adb install -r app\build\outputs\apk\debug\app-debug.apk | Out-Null
& $adb install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk | Out-Null
$out = & $adb shell am instrument -w "$app.test/androidx.test.runner.AndroidJUnitRunner"
$out | Select-String -Pattern 'OK \(|FAILURES|Tests run|^\d+\) ' | ForEach-Object { $_.Line }

# Instrumentation stops the app process; reopen it so tracking restarts.
& $adb shell monkey -p $app -c android.intent.category.LAUNCHER 1 | Out-Null
if (-not ($out -match 'OK \(')) { exit 1 }
