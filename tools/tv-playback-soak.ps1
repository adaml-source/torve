<#
.SYNOPSIS
Monitor a controlled release playback fixture without sending device input.
.DESCRIPTION
See tv_playback_soak.py for fixture creation, output probe and pause policy.
Torve must stay foreground throughout an uninterrupted playback claim.
Exit 0 = pass, 1 = failure, 2 = unavailable instrumentation or incomplete.
#>
param(
    [Parameter(Mandatory = $true)]
    [string]$Serial,
    [ValidateRange(1, 86400)][int]$DurationSeconds = 7200,
    [ValidateRange(3, 60)][int]$SampleIntervalSeconds = 30,
    [string]$PackageName = "com.torve.app.amazon",
    [string]$OutputDirectory = "build/reports/tv-soak",
    [switch]$RequireForeground,
    [ValidateSet("video", "radio", "video-only")][string]$Mode = "video",
    [string]$AudioSampleFile,
    [string]$PauseWindow,
    [ValidateRange(1, 1048576)][int]$MaxPssGrowthKiB = 65536
)
$ErrorActionPreference = 'Stop'
# Retain the old -RequireForeground invocation. The foreground is always
# required because another app can obscure the picture or supply the sound.
$collector = Join-Path $PSScriptRoot 'tv_playback_soak.py'
$options = @('--serial', $Serial, '--package', $PackageName, '--duration', $DurationSeconds,
    '--interval', $SampleIntervalSeconds, '--output', $OutputDirectory, '--mode', $Mode,
    '--max-pss-growth-kib', $MaxPssGrowthKiB)
if ($AudioSampleFile) { $options += @('--audio-sample-file', $AudioSampleFile) }
if ($PauseWindow) { $options += @('--pause-window', $PauseWindow) }
& python -B $collector @options
exit $LASTEXITCODE
