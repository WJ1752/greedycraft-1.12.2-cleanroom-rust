[CmdletBinding()]
param(
    [string]$GameDir = '',
    [string]$PreflightExe = '',
    [string]$OriginalExe = '',
    [ValidateRange(1, 10)][int]$Repetitions = 3
)

$ErrorActionPreference = 'Stop'
$repo = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (-not $GameDir) { $GameDir = Join-Path $repo 'instance/game' }
if (-not $PreflightExe) { $PreflightExe = Join-Path $repo 'bin/gc112-preflight.exe' }
if (-not $OriginalExe) { $OriginalExe = Join-Path $repo 'crates/gc112-native/target/preflight-before.exe' }
$outputDir = Join-Path $PSScriptRoot 'benchmarks'
$cacheDir = Join-Path $outputDir 'preflight-cache'
[void][IO.Directory]::CreateDirectory($outputDir)
$GameDir = (Get-Item -LiteralPath $GameDir).FullName

function ConvertTo-NativeArgument([string]$Value) {
    if ($Value -and $Value -notmatch '[\s"]') { return $Value }
    $escaped = [regex]::Replace($Value, '(\\*)"', '$1$1\"')
    '"' + [regex]::Replace($escaped, '(\\+)$', '$1$1') + '"'
}

function Invoke-Preflight([string]$Name, [string]$Exe, [string[]]$Extra, [int]$Run) {
    $stdout = Join-Path $outputDir "preflight-$Name-$Run.json"
    $stderr = Join-Path $outputDir "preflight-$Name-$Run.stderr.txt"
    $nativeArgs = @('--game-dir', $GameDir, '--json') + $Extra
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $process = Start-Process -FilePath $Exe -ArgumentList @($nativeArgs | ForEach-Object { ConvertTo-NativeArgument $_ }) `
        -WorkingDirectory $repo -WindowStyle Hidden -PassThru `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    # Start-Process -Wait waits for the entire descendant tree on Windows.
    # Time only the foreground executable; drain its detached warmer below.
    [void]$process.Handle
    $process.WaitForExit()
    $process.Refresh()
    $clock.Stop()
    if ($process.ExitCode -ne 0) { throw "$Name exited $($process.ExitCode); see $stderr" }
    $report = Get-Content -LiteralPath $stdout -Raw | ConvertFrom-Json
    if ($report.PSObject.Properties['cache_warning'] -and $report.cache_warning) {
        throw "$Name reported a cache failure: $($report.cache_warning)"
    }
    $audit = [ordered]@{}
    foreach ($field in @('jars_scanned', 'scripts_scanned', 'script_lines', 'recipe_directives',
            'stage_directives', 'corrupt_jars', 'duplicate_slugs', 'cleanroom_findings', 'digests')) {
        $audit[$field] = $report.$field
    }
    $auditText = $audit | ConvertTo-Json -Depth 12 -Compress
    if ($script:referenceAudit -and $script:referenceAudit -cne $auditText) {
        throw "$Name report/hash parity failed or game files changed during benchmark"
    }
    $script:referenceAudit = $auditText
    $blockers = @($report.cleanroom_findings | Where-Object severity -eq blocker).Count
    if (@($report.corrupt_jars).Count -or $blockers) { throw "$Name found corrupt JARs or blockers" }
    $result = [ordered]@{
        name = $Name; run = $Run; wall_ms = [Math]::Round($clock.Elapsed.TotalMilliseconds, 3)
        reported_ms = $report.elapsed_ms; exit_code = $process.ExitCode
        jars = $report.jars_scanned; scripts = $report.scripts_scanned
        bytes_warmed = $report.total_bytes_warmed; corrupt = @($report.corrupt_jars).Count
        blockers = $blockers; digest_count = @($report.digests.PSObject.Properties).Count
        report_file = [IO.Path]::GetFileName($stdout)
    }
    foreach ($property in $report.PSObject.Properties) {
        if ($property.Name -match 'cache|background|warm_pid|verified|warm_mode') {
            $result[$property.Name] = $property.Value
        }
    }
    # Exclude detached warmer completion from foreground timing; drain before next sample.
    foreach ($pidName in @('warm_pid', 'background_pid', 'warmer_pid')) {
        $property = $report.PSObject.Properties[$pidName]
        if ($property -and $property.Value) {
            $child = Get-Process -Id ([int]$property.Value) -ErrorAction SilentlyContinue
            if ($child) { $child | Wait-Process -Timeout 30 -ErrorAction Stop }
        }
    }
    if ($report.PSObject.Properties['warm_status_file'] -and $report.warm_status_file) {
        $receipt = [IO.File]::ReadAllText($report.warm_status_file)
        if (-not $receipt.StartsWith("complete`n")) { throw "Background warming failed: $receipt" }
        $result['background_receipt'] = $receipt.Trim()
    }
    [pscustomobject]$result
}

$rows = @()
$script:referenceAudit = $null
if (Test-Path -LiteralPath $OriginalExe -PathType Leaf) {
    for ($run = 1; $run -le $Repetitions; $run++) {
        $rows += Invoke-Preflight 'original-hot' $OriginalExe @() $run
    }
}
$rows += Invoke-Preflight 'cache-seed' $PreflightExe @('--cache-dir', $cacheDir) 0
for ($run = 1; $run -le $Repetitions; $run++) {
    $rows += Invoke-Preflight 'uncached' $PreflightExe @('--cache-dir', $cacheDir, '--no-cache') $run
    $rows += Invoke-Preflight 'cached-sync' $PreflightExe @('--cache-dir', $cacheDir) $run
    $rows += Invoke-Preflight 'cached-async' $PreflightExe @('--cache-dir', $cacheDir, '--async-warm') $run
}
$summary = foreach ($group in ($rows | Group-Object name)) {
    $times = @($group.Group.wall_ms | Sort-Object)
    $internal = @($group.Group.reported_ms | Sort-Object)
    [pscustomobject]@{
        name = $group.Name; samples = $times.Count
        median_wall_ms = $times[[int][Math]::Floor($times.Count / 2)]
        min_wall_ms = $times[0]; max_wall_ms = $times[-1]
        median_reported_ms = $internal[[int][Math]::Floor($internal.Count / 2)]
    }
}
[pscustomobject]@{
    measured_at_utc = [DateTime]::UtcNow.ToString('o'); game_dir = $GameDir
    preflight_exe = $PreflightExe; original_exe = $OriginalExe
    measurement = 'PowerShell Start-Process Hidden plus root-process WaitForExit; descendant warming drained after foreground stopwatch'
    os_cache = 'No system page-cache flush. Shared host and live worker edits can affect samples.'
    audit_and_digest_parity = 'PASS: every sample has identical counts/findings and all file digests'
    summary = @($summary); samples = $rows
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $outputDir 'preflight-after.json') -Encoding UTF8
$summary | Format-Table -AutoSize
