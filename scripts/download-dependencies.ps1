param(
    [ValidateRange(1, 10)]
    [int]$Attempts = 3,

    [string]$GradleUserHome = "",

    [switch]$BuildDebug,

    [switch]$RefreshDependencies
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$logDir = Join-Path $repoRoot "logs"
$gradleVersion = "8.9"
$gradleExe = Join-Path $repoRoot "gradlew.bat"
$gradleSha256 = "d725d707bfabd4dfdc958c624003b3c80accc03f7037b5122c4b1d0ef15cecab"
$gradleMirrors = @(
    "https://repo.huaweicloud.com/gradle/gradle-$gradleVersion-bin.zip",
    "https://mirrors.aliyun.com/gradle/distributions/v$gradleVersion.0/gradle-$gradleVersion-bin.zip"
)

if ([string]::IsNullOrWhiteSpace($GradleUserHome)) {
    $GradleUserHome = Join-Path $repoRoot ".gradle-user-home"
}

$androidStudioJava = "D:\androidstudio\jbr"
if (Test-Path -LiteralPath (Join-Path $androidStudioJava "bin\java.exe")) {
    $env:JAVA_HOME = $androidStudioJava
}

if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME) -or
    -not (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    throw "A Java runtime was not found. Expected Android Studio JBR at D:\androidstudio\jbr."
}

$env:GRADLE_USER_HOME = $GradleUserHome
$env:JAVA_TOOL_OPTIONS = "-Dfile.encoding=UTF-8"
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding

New-Item -ItemType Directory -Force -Path $logDir | Out-Null
New-Item -ItemType Directory -Force -Path $GradleUserHome | Out-Null

[Net.ServicePointManager]::SecurityProtocol =
    [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
Add-Type -AssemblyName System.Net.Http

function Format-ByteSize {
    param([double]$Bytes)

    if ($Bytes -ge 1GB) { return ("{0:N2} GB" -f ($Bytes / 1GB)) }
    if ($Bytes -ge 1MB) { return ("{0:N1} MB" -f ($Bytes / 1MB)) }
    if ($Bytes -ge 1KB) { return ("{0:N1} KB" -f ($Bytes / 1KB)) }
    return ("{0:N0} B" -f $Bytes)
}

function Format-TimeValue {
    param([double]$Seconds)

    if ([double]::IsNaN($Seconds) -or [double]::IsInfinity($Seconds) -or $Seconds -lt 0) {
        return "calculating"
    }

    $value = [TimeSpan]::FromSeconds([Math]::Ceiling($Seconds))
    if ($value.TotalHours -ge 1) { return $value.ToString("hh\:mm\:ss") }
    return $value.ToString("mm\:ss")
}

function Test-FileHash {
    param(
        [string]$Path,
        [string]$ExpectedSha256
    )

    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $false }
    $actual = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
    return $actual -eq $ExpectedSha256.ToLowerInvariant()
}

function Convert-BytesToBase36 {
    param([byte[]]$Bytes)

    $alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
    $working = New-Object "System.Collections.Generic.List[int]"
    foreach ($byte in $Bytes) { $working.Add([int]$byte) }
    $result = ""

    while ($working.Count -gt 0) {
        $carry = 0
        $next = New-Object "System.Collections.Generic.List[int]"

        foreach ($digit in $working) {
            $value = ($carry * 256) + $digit
            $quotient = [int][Math]::Floor($value / 36)
            $carry = $value % 36
            if ($next.Count -gt 0 -or $quotient -gt 0) {
                $next.Add($quotient)
            }
        }

        $result = $alphabet[$carry] + $result
        $working = $next
    }

    if ($result.Length -eq 0) { return "0" }
    return $result
}

function Get-GradleDistributionHash {
    param([string]$DistributionUrl)

    $md5 = [System.Security.Cryptography.MD5]::Create()
    try {
        $urlBytes = [System.Text.Encoding]::UTF8.GetBytes($DistributionUrl)
        return Convert-BytesToBase36 -Bytes $md5.ComputeHash($urlBytes)
    }
    finally {
        $md5.Dispose()
    }
}

function Test-IsRetryableDownloadFailure {
    param(
        [string]$StandardOutputLog,
        [string]$StandardErrorLog
    )

    $parts = New-Object System.Collections.Generic.List[string]
    foreach ($path in @($StandardOutputLog, $StandardErrorLog)) {
        if (Test-Path -LiteralPath $path -PathType Leaf) {
            $parts.Add((Get-Content -LiteralPath $path -Raw -Encoding UTF8 -ErrorAction SilentlyContinue))
        }
    }

    $text = $parts -join "`n"
    $retryablePatterns = @(
        "timed out",
        "timeout",
        "could not get resource",
        "could not get",
        "could not head",
        "connection reset",
        "connection refused",
        "remote host terminated",
        "handshake_failure",
        "unknownhostexception",
        "temporary failure",
        "no route to host",
        "server returned http response code: 5",
        "status code 502",
        "status code 503",
        "status code 504",
        "status code 429"
    )

    foreach ($pattern in $retryablePatterns) {
        if ($text.IndexOf($pattern, [System.StringComparison]::OrdinalIgnoreCase) -ge 0) {
            return $true
        }
    }

    return $false
}

function Save-FileWithProgress {
    param(
        [string[]]$Urls,
        [string]$Destination,
        [string]$ExpectedSha256,
        [int]$RetryCount
    )

    if (Test-FileHash -Path $Destination -ExpectedSha256 $ExpectedSha256) {
        Write-Host "Gradle archive is already complete and verified."
        return
    }

    if (Test-Path -LiteralPath $Destination) {
        Remove-Item -LiteralPath $Destination -Force
    }

    $partial = "$Destination.part"
    $lastError = $null

    for ($attempt = 1; $attempt -le $RetryCount; $attempt++) {
        $url = $Urls[($attempt - 1) % $Urls.Count]
        $client = $null
        $request = $null
        $response = $null
        $inputStream = $null
        $outputStream = $null

        try {
            Write-Host ""
            Write-Host "Gradle download attempt $attempt of $RetryCount"
            Write-Host "Mirror: $url"

            $existingBytes = 0L
            if (Test-Path -LiteralPath $partial -PathType Leaf) {
                $existingBytes = (Get-Item -LiteralPath $partial).Length
            }

            $handler = New-Object System.Net.Http.HttpClientHandler
            $client = New-Object System.Net.Http.HttpClient($handler)
            $client.Timeout = [TimeSpan]::FromMinutes(60)
            $client.DefaultRequestHeaders.UserAgent.ParseAdd("ScreenRest-Dependency-Downloader/1.0")

            $request = New-Object System.Net.Http.HttpRequestMessage(
                [System.Net.Http.HttpMethod]::Get,
                $url
            )
            if ($existingBytes -gt 0) {
                $request.Headers.Range = New-Object System.Net.Http.Headers.RangeHeaderValue(
                    $existingBytes,
                    $null
                )
            }

            $response = $client.SendAsync(
                $request,
                [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead
            ).GetAwaiter().GetResult()
            $response.EnsureSuccessStatusCode()

            $isPartialResponse = [int]$response.StatusCode -eq 206
            if (-not $isPartialResponse) {
                $existingBytes = 0L
            }

            $remainingLength = $response.Content.Headers.ContentLength
            $totalBytes = if ($null -ne $remainingLength) {
                $existingBytes + [int64]$remainingLength
            } else {
                0L
            }

            $fileMode = if ($isPartialResponse -and $existingBytes -gt 0) {
                [System.IO.FileMode]::Append
            } else {
                [System.IO.FileMode]::Create
            }

            $inputStream = $response.Content.ReadAsStreamAsync().GetAwaiter().GetResult()
            $outputStream = New-Object System.IO.FileStream(
                $partial,
                $fileMode,
                [System.IO.FileAccess]::Write,
                [System.IO.FileShare]::None,
                1048576,
                [System.IO.FileOptions]::SequentialScan
            )

            $buffer = New-Object byte[] 1048576
            $downloadedThisAttempt = 0L
            $watch = [System.Diagnostics.Stopwatch]::StartNew()
            $lastUiUpdate = [TimeSpan]::Zero

            while (($read = $inputStream.Read($buffer, 0, $buffer.Length)) -gt 0) {
                $outputStream.Write($buffer, 0, $read)
                $downloadedThisAttempt += $read

                if (($watch.Elapsed - $lastUiUpdate).TotalMilliseconds -ge 250) {
                    $currentBytes = $existingBytes + $downloadedThisAttempt
                    $speed = if ($watch.Elapsed.TotalSeconds -gt 0) {
                        $downloadedThisAttempt / $watch.Elapsed.TotalSeconds
                    } else {
                        0
                    }

                    if ($totalBytes -gt 0) {
                        $percent = [Math]::Min(100, ($currentBytes * 100.0 / $totalBytes))
                        $eta = if ($speed -gt 0) { ($totalBytes - $currentBytes) / $speed } else { [double]::NaN }
                        $status = "{0:N1}% | {1} / {2} | {3}/s | ETA {4}" -f
                            $percent,
                            (Format-ByteSize $currentBytes),
                            (Format-ByteSize $totalBytes),
                            (Format-ByteSize $speed),
                            (Format-TimeValue $eta)
                        Write-Progress -Id 1 -Activity "Downloading Gradle $gradleVersion" `
                            -Status $status -PercentComplete $percent
                    } else {
                        $status = "{0} | {1}/s | ETA calculating" -f
                            (Format-ByteSize $currentBytes),
                            (Format-ByteSize $speed)
                        Write-Progress -Id 1 -Activity "Downloading Gradle $gradleVersion" `
                            -Status $status -PercentComplete -1
                    }

                    $lastUiUpdate = $watch.Elapsed
                }
            }

            $outputStream.Flush()
            $outputStream.Dispose()
            $outputStream = $null
            $inputStream.Dispose()
            $inputStream = $null
            Write-Progress -Id 1 -Activity "Downloading Gradle $gradleVersion" -Completed

            Move-Item -LiteralPath $partial -Destination $Destination -Force
            Write-Host "Verifying SHA-256..."
            if (-not (Test-FileHash -Path $Destination -ExpectedSha256 $ExpectedSha256)) {
                Remove-Item -LiteralPath $Destination -Force
                throw "The downloaded Gradle archive failed SHA-256 verification."
            }

            Write-Host "Gradle archive verified: $(Format-ByteSize ((Get-Item -LiteralPath $Destination).Length))"
            return
        }
        catch {
            $lastError = $_
            Write-Progress -Id 1 -Activity "Downloading Gradle $gradleVersion" -Completed
            Write-Warning $_.Exception.Message
            if ($attempt -lt $RetryCount) {
                Write-Host "The partial file will be resumed from another domestic mirror."
                Start-Sleep -Seconds 2
            }
        }
        finally {
            if ($null -ne $outputStream) { $outputStream.Dispose() }
            if ($null -ne $inputStream) { $inputStream.Dispose() }
            if ($null -ne $response) { $response.Dispose() }
            if ($null -ne $request) { $request.Dispose() }
            if ($null -ne $client) { $client.Dispose() }
        }
    }

    throw "Gradle download failed after $RetryCount attempts. Last error: $lastError"
}

function Invoke-GradleMonitored {
    param(
        [string]$Activity,
        [string[]]$Arguments,
        [string]$LogPrefix,
        [switch]$ReadDependencyMarkers
    )

    $stdoutLog = Join-Path $logDir "$LogPrefix.out.log"
    $stderrLog = Join-Path $logDir "$LogPrefix.error.log"
    if (Test-Path -LiteralPath $stdoutLog) { Remove-Item -LiteralPath $stdoutLog -Force }
    if (Test-Path -LiteralPath $stderrLog) { Remove-Item -LiteralPath $stderrLog -Force }

    $watch = [System.Diagnostics.Stopwatch]::StartNew()
    $utf8WithoutBom = New-Object System.Text.UTF8Encoding($false)
    $writer = New-Object System.IO.StreamWriter($stdoutLog, $false, $utf8WithoutBom)
    $writer.AutoFlush = $true
    $nativeExitCode = 1
    $savedErrorActionPreference = $ErrorActionPreference

    try {
        Push-Location $repoRoot
        try {
            # Windows PowerShell 5.1 wraps every native stderr line in a
            # non-terminating NativeCommandError. JAVA_TOOL_OPTIONS and some
            # Gradle warnings use stderr even when the build succeeds. Keep
            # those lines in the merged log instead of allowing the script's
            # global "Stop" preference to terminate this phase.
            $ErrorActionPreference = "Continue"
            & $gradleExe @Arguments 2>&1 | ForEach-Object {
                $line = $_.ToString()
                $writer.WriteLine($line)

                if ($ReadDependencyMarkers -and
                    $line -match '^SCREENREST_PROGRESS\|(BEGIN|END)\|(\d+)\|(\d+)\|(.*)$') {
                    $state = $Matches[1]
                    $index = [int]$Matches[2]
                    $total = [int]$Matches[3]
                    $label = $Matches[4]
                    $completed = if ($state -eq "END") { $index } else { $index - 1 }
                    $percent = if ($total -gt 0) {
                        [Math]::Min(100, [Math]::Floor($completed * 100.0 / $total))
                    } else {
                        0
                    }

                    $etaText = "calculating"
                    if ($completed -gt 0 -and $completed -lt $total) {
                        $secondsPerItem = $watch.Elapsed.TotalSeconds / $completed
                        $etaText = Format-TimeValue ($secondsPerItem * ($total - $completed))
                    } elseif ($completed -ge $total -and $total -gt 0) {
                        $etaText = "00:00"
                    }

                    if ($label.Length -gt 58) { $label = $label.Substring(0, 55) + "..." }
                    $status = "{0}/{1} | {2} | Elapsed {3} | ETA {4}" -f
                        $completed,
                        $total,
                        $label,
                        (Format-TimeValue $watch.Elapsed.TotalSeconds),
                        $etaText
                    Write-Progress -Id 2 -Activity $Activity -Status $status -PercentComplete $percent
                } else {
                    Write-Host $line
                }
            }
            $nativeExitCode = if ($null -eq $LASTEXITCODE) { 1 } else { [int]$LASTEXITCODE }
        }
        finally {
            $ErrorActionPreference = $savedErrorActionPreference
            Pop-Location
        }
    }
    finally {
        Write-Progress -Id 2 -Activity $Activity -Completed
        $writer.Dispose()
    }

    $logText = Get-Content -LiteralPath $stdoutLog -Raw -Encoding UTF8 -ErrorAction SilentlyContinue
    $reportedSuccess = $logText -match '(?m)^BUILD SUCCESSFUL\b'
    $reportedFailure = $logText -match '(?m)^BUILD FAILED\b'
    $resolvedExitCode = if ($reportedSuccess -and -not $reportedFailure) {
        0
    } else {
        $nativeExitCode
    }

    if ($resolvedExitCode -ne 0) {
        Write-Host ""
        Write-Host "Gradle phase failed. Recent output:"
        Get-Content -LiteralPath $stdoutLog -Tail 60 -Encoding UTF8 -ErrorAction SilentlyContinue |
            ForEach-Object { Write-Host $_ }
    }

    return [int]$resolvedExitCode
}

Write-Host "Project: $repoRoot"
Write-Host "JAVA_HOME: $env:JAVA_HOME"
Write-Host "GRADLE_USER_HOME: $env:GRADLE_USER_HOME"
Write-Host "Maven mirrors: Aliyun (primary), Huawei Cloud (fallback)"
Write-Host "Logs: $logDir"
Write-Host "Mode: debug APK dependencies only (tests and release-only configurations are excluded)"

Write-Host ""
Write-Host "[1/3] Preparing Gradle $gradleVersion from domestic mirrors..."
$distributionName = "gradle-$gradleVersion-bin"
$distributionHash = Get-GradleDistributionHash -DistributionUrl $gradleMirrors[0]
$distributionDir = Join-Path $GradleUserHome "wrapper\dists\$distributionName\$distributionHash"
$gradleArchive = Join-Path $distributionDir "$distributionName.zip"
$installedGradleExe = Join-Path $distributionDir "gradle-$gradleVersion\bin\gradle.bat"
$installedMarker = "$gradleArchive.ok"
New-Item -ItemType Directory -Force -Path $distributionDir | Out-Null

if ((Test-Path -LiteralPath $installedGradleExe -PathType Leaf) -and
    (Test-Path -LiteralPath $installedMarker -PathType Leaf)) {
    Write-Host "Gradle $gradleVersion is already installed in the project cache."
} else {
    Save-FileWithProgress -Urls $gradleMirrors -Destination $gradleArchive `
        -ExpectedSha256 $gradleSha256 -RetryCount $Attempts
}

$initScript = Join-Path $PSScriptRoot "resolve-dependencies.init.gradle"
if (-not (Test-Path -LiteralPath $initScript -PathType Leaf)) {
    throw "Dependency resolver init script was not found: $initScript"
}
$taskProgressScript = Join-Path $PSScriptRoot "task-progress.init.gradle"
if (-not (Test-Path -LiteralPath $taskProgressScript -PathType Leaf)) {
    throw "Task progress init script was not found: $taskProgressScript"
}

$downloadSucceeded = $false
Write-Host ""
Write-Host "[2/3] Resolving the libraries and compiler components required by the debug APK..."
for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
    Write-Host ""
    Write-Host "Dependency resolution attempt $attempt of $Attempts"

    $resolveArguments = @(
        "--init-script", $initScript,
        "screenRestDownloadDependencies",
        "--no-daemon",
        "--console=plain",
        "--stacktrace",
        "--warning-mode", "all"
    )
    if ($RefreshDependencies) {
        $resolveArguments += "--refresh-dependencies"
    }

    $exitCode = Invoke-GradleMonitored `
        -Activity "Configuring and downloading Android libraries" `
        -Arguments $resolveArguments `
        -LogPrefix "dependency-download-attempt-$attempt" `
        -ReadDependencyMarkers

    if ($exitCode -eq 0) {
        $downloadSucceeded = $true
        break
    }

    $attemptOutLog = Join-Path $logDir "dependency-download-attempt-$attempt.out.log"
    $attemptErrorLog = Join-Path $logDir "dependency-download-attempt-$attempt.error.log"
    $retryable = Test-IsRetryableDownloadFailure `
        -StandardOutputLog $attemptOutLog `
        -StandardErrorLog $attemptErrorLog

    if (-not $retryable) {
        Write-Host "The failure is a deterministic Gradle/project error, not a network interruption."
        Write-Host "Automatic retries were stopped so completed downloads remain cached."
        break
    }

    if ($attempt -lt $Attempts) {
        Write-Host "Retrying with the configured domestic mirrors..."
        Start-Sleep -Seconds 2
    }
}

if (-not $downloadSucceeded) {
    throw "Dependency configuration did not complete. See the latest dependency log in $logDir."
}

Write-Host ""
Write-Host "[3/3] Preparing Android resource tools (including the Windows AAPT2 artifact)..."
$resourceWarmupSucceeded = $false
for ($attempt = 1; $attempt -le $Attempts; $attempt++) {
    $resourceArguments = @(
        "--init-script", $taskProgressScript,
        ":app:processDebugResources",
        "--rerun-tasks",
        "--no-daemon",
        "--console=plain",
        "--stacktrace",
        "--warning-mode", "all"
    )
    if ($RefreshDependencies) {
        $resourceArguments += "--refresh-dependencies"
    }

    $resourceExitCode = Invoke-GradleMonitored `
        -Activity "Downloading Android build tools and preparing resources" `
        -Arguments $resourceArguments `
        -LogPrefix "resource-warmup-attempt-$attempt" `
        -ReadDependencyMarkers

    if ($resourceExitCode -eq 0) {
        $resourceWarmupSucceeded = $true
        break
    }

    $resourceOutLog = Join-Path $logDir "resource-warmup-attempt-$attempt.out.log"
    $resourceErrorLog = Join-Path $logDir "resource-warmup-attempt-$attempt.error.log"
    $resourceRetryable = Test-IsRetryableDownloadFailure `
        -StandardOutputLog $resourceOutLog `
        -StandardErrorLog $resourceErrorLog

    if (-not $resourceRetryable) {
        Write-Host "Resource warm-up failed for a deterministic Gradle/project reason."
        break
    }

    if ($attempt -lt $Attempts) {
        Write-Host "Retrying Android build-tool download from the domestic mirrors..."
        Start-Sleep -Seconds 2
    }
}

if (-not $resourceWarmupSucceeded) {
    throw "Android resource-tool preparation did not complete. See the latest resource log in $logDir."
}

Write-Host ""
Write-Host "Dependency download completed successfully."

if ($BuildDebug) {
    Write-Host ""
    Write-Host "Building the debug APK..."
    $buildArguments = @(
        "--init-script", $taskProgressScript,
        ":app:assembleDebug",
        "--no-daemon",
        "--console=plain",
        "--stacktrace",
        "--warning-mode", "all"
    )
    $buildExitCode = Invoke-GradleMonitored `
        -Activity "Building debug APK" `
        -Arguments $buildArguments `
        -LogPrefix "debug-build" `
        -ReadDependencyMarkers

    if ($buildExitCode -ne 0) {
        throw "Debug APK build failed. See $logDir."
    }

    $apk = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
    Write-Host "Debug APK created: $apk"
}
