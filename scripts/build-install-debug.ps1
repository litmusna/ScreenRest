[CmdletBinding()]
param(
    [string]$DeviceSerial = "",
    [switch]$SkipBuild,
    [switch]$SkipInstall,
    [switch]$SkipLaunch
)

$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()

$scriptDirectory = Split-Path -Parent $PSCommandPath
$projectDirectory = Split-Path -Parent $scriptDirectory
$javaHome = "D:\androidstudio\jbr"
$androidSdk = "D:\Android\Sdk"
$gradleUserHome = Join-Path $projectDirectory ".gradle-user-home"
$gradleWrapper = Join-Path $projectDirectory "gradlew.bat"
$adb = Join-Path $androidSdk "platform-tools\adb.exe"
$apk = Join-Path $projectDirectory "app\build\outputs\apk\debug\app-debug.apk"
$compatDirectory = Join-Path $scriptDirectory ".jvm-compat"
$compatAgentSource = Join-Path $scriptDirectory "DisableUnixDomainSocketsAgent.java"
$compatAgentManifest = Join-Path $scriptDirectory "disable-unix-domain-sockets-agent.mf"
$compatAgentJar = Join-Path $compatDirectory "disable-unix-domain-sockets-agent.jar"
$javac = Join-Path $javaHome "bin\javac.exe"
$jarTool = Join-Path $javaHome "bin\jar.exe"

if (-not (Test-Path -LiteralPath $javaHome -PathType Container)) {
    throw "Android Studio JBR was not found: $javaHome"
}
if (-not (Test-Path -LiteralPath $gradleWrapper -PathType Leaf)) {
    throw "Gradle Wrapper was not found: $gradleWrapper"
}
if (-not (Test-Path -LiteralPath $adb -PathType Leaf)) {
    throw "ADB was not found: $adb"
}

$env:JAVA_HOME = $javaHome
$env:ANDROID_HOME = $androidSdk
$env:GRADLE_USER_HOME = $gradleUserHome

# Android Studio's JBR 21 can select Windows Unix-domain sockets for Gradle's
# wake-up pipe. On affected Windows builds, bind succeeds but connect fails.
# This build-only agent makes the JDK fall back to its TCP loopback pipe.
New-Item -ItemType Directory -Path $compatDirectory -Force | Out-Null
& $javac -d $compatDirectory $compatAgentSource
if ($LASTEXITCODE -ne 0) {
    throw "JVM compatibility agent compilation failed with exit code $LASTEXITCODE."
}
& $jarTool --create --file $compatAgentJar --manifest $compatAgentManifest `
    -C $compatDirectory "DisableUnixDomainSocketsAgent.class"
if ($LASTEXITCODE -ne 0) {
    throw "JVM compatibility agent packaging failed with exit code $LASTEXITCODE."
}
$env:GRADLE_OPTS = "-javaagent:$compatAgentJar"
$gradleJvmArguments =
    "-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8 -javaagent:$compatAgentJar"

Push-Location $projectDirectory
try {
    if (-not $SkipBuild) {
        Write-Host "[1/4] Building the debug APK from the local offline cache..." -ForegroundColor Cyan
        & $gradleWrapper :app:assembleDebug --offline --no-daemon `
            --console=plain $gradleJvmArguments
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE."
        }
    } else {
        Write-Host "[1/4] Build skipped." -ForegroundColor DarkGray
    }

    if (-not (Test-Path -LiteralPath $apk -PathType Leaf)) {
        throw "APK was not found: $apk"
    }

    $apkFile = Get-Item -LiteralPath $apk
    $apkHash = Get-FileHash -LiteralPath $apk -Algorithm SHA256
    Write-Host "[2/4] APK ready: $([Math]::Round($apkFile.Length / 1MB, 2)) MiB" -ForegroundColor Green
    Write-Host "      SHA-256: $($apkHash.Hash)"

    if ($SkipInstall) {
        Write-Host "[3/4] Install skipped." -ForegroundColor DarkGray
    } else {
        if ([string]::IsNullOrWhiteSpace($DeviceSerial)) {
            $DeviceSerial = (& $adb get-serialno | Out-String).Trim()
            if ($LASTEXITCODE -ne 0 -or $DeviceSerial -eq "unknown") {
                throw "Connect one authorized device, or specify -DeviceSerial."
            }
        }
        $deviceState = (& $adb -s $DeviceSerial get-state 2>&1 | Out-String).Trim()
        if ($LASTEXITCODE -ne 0 -or $deviceState -ne "device") {
            throw "Device $DeviceSerial is unavailable. Check USB debugging authorization and the cable."
        }

        Write-Host "[3/4] Installing on device $DeviceSerial..." -ForegroundColor Cyan
        Write-Host "      Keep the phone unlocked and approve any USB install prompt."
        & $adb -s $DeviceSerial install -r -t $apk
        if ($LASTEXITCODE -ne 0) {
            throw "APK install failed with exit code $LASTEXITCODE."
        }
    }

    if ($SkipLaunch -or $SkipInstall) {
        Write-Host "[4/4] Launch skipped." -ForegroundColor DarkGray
    } else {
        Write-Host "[4/4] Launching ScreenRest..." -ForegroundColor Cyan
        & $adb -s $DeviceSerial shell am start -W `
            -n com.litmus.screenrest/.MainActivity
        if ($LASTEXITCODE -ne 0) {
            throw "App launch failed with exit code $LASTEXITCODE."
        }
    }

    Write-Host "Done." -ForegroundColor Green
    Write-Host "APK: $apk"
} finally {
    Pop-Location
}
