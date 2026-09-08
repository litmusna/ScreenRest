param(
    [switch]$WhatIf
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$repoRoot = [System.IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$gradleUserHome = Join-Path $repoRoot ".gradle-user-home"
$projectGradle = Join-Path $repoRoot ".gradle"
$offlineRepo = Join-Path $repoRoot "offline-repo"
$bootstrapRoot = Join-Path $repoRoot ".gradle-bootstrap"

function Test-IsInsideProject {
    param([string]$Path)

    $fullPath = [System.IO.Path]::GetFullPath($Path)
    $rootWithSeparator = $repoRoot.TrimEnd('\') + '\'
    return $fullPath.StartsWith($rootWithSeparator, [System.StringComparison]::OrdinalIgnoreCase)
}

function Get-ItemByteSize {
    param([System.IO.FileSystemInfo]$Item)

    if (-not $Item.PSIsContainer) { return [int64]$Item.Length }
    $sum = (Get-ChildItem -LiteralPath $Item.FullName -Recurse -Force -File -ErrorAction SilentlyContinue |
        Measure-Object -Property Length -Sum).Sum
    if ($null -eq $sum) { return 0L }
    return [int64]$sum
}

# A local Gradle daemon may still be writing to the same cache after Ctrl+C.
$activeDaemonIds = @()
$daemonRoot = Join-Path $gradleUserHome "daemon"
if (Test-Path -LiteralPath $daemonRoot) {
    Get-ChildItem -LiteralPath $daemonRoot -Recurse -Filter "daemon-*.out.log" -File -ErrorAction SilentlyContinue |
        ForEach-Object {
            if ($_.BaseName -match '^daemon-(\d+)\.out$') {
                $processId = [int]$Matches[1]
                if (Get-Process -Id $processId -ErrorAction SilentlyContinue) {
                    $activeDaemonIds += $processId
                }
            }
        }
}

$activeDaemonIds = @($activeDaemonIds | Sort-Object -Unique)
if ($activeDaemonIds.Count -gt 0) {
    throw "A Gradle process is still using this project cache (PID: $($activeDaemonIds -join ', ')). Close Android Studio/build terminals, wait a few seconds, and run cleanup again."
}

$candidates = New-Object System.Collections.Generic.List[System.IO.FileSystemInfo]
$tempRoot = Join-Path $gradleUserHome ".tmp"

if (Test-Path -LiteralPath $tempRoot) {
    Get-ChildItem -LiteralPath $tempRoot -Force -ErrorAction SilentlyContinue |
        ForEach-Object { $candidates.Add($_) }
}

$scanRoots = @($gradleUserHome, $projectGradle, $offlineRepo, $bootstrapRoot)
$residuePatterns = @("*.part", "*.tmp", "*.download", "*.crdownload", "*.lck", "*.lock")

foreach ($scanRoot in $scanRoots) {
    if (-not (Test-Path -LiteralPath $scanRoot)) { continue }

    Get-ChildItem -LiteralPath $scanRoot -Recurse -Force -ErrorAction SilentlyContinue |
        Where-Object {
            $name = $_.Name
            @($residuePatterns | Where-Object { $name -like $_ }).Count -gt 0
        } |
        ForEach-Object {
            if (-not $_.FullName.StartsWith($tempRoot + '\', [System.StringComparison]::OrdinalIgnoreCase)) {
                $candidates.Add($_)
            }
        }
}

# Keep only the highest matching parent when a matching directory contains other candidates.
$selected = New-Object System.Collections.Generic.List[System.IO.FileSystemInfo]
$ordered = $candidates |
    Sort-Object @{ Expression = { $_.FullName.Length }; Ascending = $true }, FullName -Unique

foreach ($candidate in $ordered) {
    if (-not (Test-IsInsideProject -Path $candidate.FullName)) {
        throw "Safety check refused a path outside the project: $($candidate.FullName)"
    }

    $hasSelectedParent = $false
    foreach ($parent in $selected) {
        if ($candidate.FullName.StartsWith(
                $parent.FullName.TrimEnd('\') + '\',
                [System.StringComparison]::OrdinalIgnoreCase
            )) {
            $hasSelectedParent = $true
            break
        }
    }

    if (-not $hasSelectedParent) {
        $selected.Add($candidate)
    }
}

if ($selected.Count -eq 0) {
    Write-Host "No incomplete dependency downloads were found."
    exit 0
}

$totalBytes = 0L
foreach ($item in $selected) {
    $totalBytes += Get-ItemByteSize -Item $item
}

Write-Host "Project: $repoRoot"
Write-Host "Incomplete/cache-lock items found: $($selected.Count)"
Write-Host ("Space to release: {0:N1} MB" -f ($totalBytes / 1MB))
Write-Host "Completed JAR, AAR, POM, and Gradle cache files will be kept."
Write-Host ""

$removedBytes = 0L
for ($index = 0; $index -lt $selected.Count; $index++) {
    $item = $selected[$index]
    $itemBytes = Get-ItemByteSize -Item $item
    $percent = [Math]::Floor((($index + 1) * 100.0) / $selected.Count)
    Write-Progress -Id 1 -Activity "Cleaning incomplete dependency downloads" `
        -Status "$($index + 1)/$($selected.Count): $($item.Name)" `
        -PercentComplete $percent

    if ($WhatIf) {
        Write-Host "Would remove: $($item.FullName)"
    } else {
        Remove-Item -LiteralPath $item.FullName -Recurse -Force
        Write-Host "Removed: $($item.FullName)"
        $removedBytes += $itemBytes
    }
}

Write-Progress -Id 1 -Activity "Cleaning incomplete dependency downloads" -Completed
Write-Host ""
if ($WhatIf) {
    Write-Host "Preview completed. Nothing was deleted."
} else {
    Write-Host ("Cleanup completed. Released approximately {0:N1} MB." -f ($removedBytes / 1MB))
}
