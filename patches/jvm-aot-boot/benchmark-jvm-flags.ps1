[CmdletBinding()]
param(
    [string]$JavaExe = '',
    [ValidateRange(1, 10)][int]$Repetitions = 3
)

$ErrorActionPreference = 'Stop'
if (-not $JavaExe) {
    $JavaExe = Join-Path $env:APPDATA 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin/java.exe'
}
$JavaExe = (Get-Item -LiteralPath $JavaExe).FullName
$outputDir = Join-Path $PSScriptRoot 'benchmarks/jvm-flags'
[void][IO.Directory]::CreateDirectory($outputDir)

function Invoke-Version([string]$Name, [string[]]$Flags, [int]$Run) {
    $stdout = Join-Path $outputDir "$Name-$Run.stdout.txt"
    $stderr = Join-Path $outputDir "$Name-$Run.stderr.txt"
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $process = Start-Process -FilePath $JavaExe -ArgumentList @($Flags + '-version') `
        -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -PassThru -Wait `
        -RedirectStandardOutput $stdout -RedirectStandardError $stderr
    $clock.Stop()
    $messages = [IO.File]::ReadAllText($stderr)
    $workingSet = $null
    $cpuMs = $null
    try { $workingSet = $process.PeakWorkingSet64; $cpuMs = $process.TotalProcessorTime.TotalMilliseconds } catch {}
    [pscustomobject]@{
        name = $Name; run = $Run; flags = $Flags; exit_code = $process.ExitCode
        wall_ms = [Math]::Round($clock.Elapsed.TotalMilliseconds, 3)
        cpu_ms = $cpuMs; peak_working_set_bytes = $workingSet
        diagnostics = $messages.Trim(); stdout_file = [IO.Path]::GetFileName($stdout)
        stderr_file = [IO.Path]::GetFileName($stderr)
    }
}

# -version only measures process/VM creation. It does not execute game code or JIT it.
$g1 = @('-Xms512M', '-Xmx4G', '-XX:+UseG1GC')
$pack = @($g1 + '-XX:+UseCompactObjectHeaders' + '-XX:+UseStringDeduplication')
$cases = @(
    @{Name='baseline'; Flags=@()}
    @{Name='g1'; Flags=$g1}
    @{Name='g1-compact'; Flags=@($g1 + '-XX:+UseCompactObjectHeaders')}
    @{Name='g1-no-compact'; Flags=@($g1 + '-XX:-UseCompactObjectHeaders')}
    @{Name='pack'; Flags=$pack}
    @{Name='pack-ci2'; Flags=@($pack + '-XX:CICompilerCount=2')}
    @{Name='pack-ci4'; Flags=@($pack + '-XX:CICompilerCount=4')}
    @{Name='pack-ci8'; Flags=@($pack + '-XX:CICompilerCount=8')}
    @{Name='pack-tier1'; Flags=@($pack + '-XX:TieredStopAtLevel=1')}
    @{Name='pack-threshold1000'; Flags=@($pack + '-XX:CompileThreshold=1000')}
    @{Name='pack-threshold10000'; Flags=@($pack + '-XX:CompileThreshold=10000')}
    @{Name='pack-diagnostic'; Flags=@($pack + '-XX:+UnlockDiagnosticVMOptions')}
    @{Name='pack-noverify'; Flags=@($pack + '-noverify')}
    @{Name='pack-xverify-none'; Flags=@($pack + '-Xverify:none')}
)

# Warm the JVM executable/DLL pages once; keep the actual diagnostics as provenance.
$warmup = Invoke-Version 'warmup' @() 0
$rows = @()
# Interleave configurations to reduce order drift on the shared development host.
for ($run = 1; $run -le $Repetitions; $run++) {
    foreach ($case in $cases) { $rows += Invoke-Version $case.Name $case.Flags $run }
}
$summary = foreach ($case in $cases) {
    $samples = @($rows | Where-Object name -eq $case.Name)
    $times = @($samples.wall_ms | Sort-Object)
    [pscustomobject]@{
        name = $case.Name; runs = $samples.Count
        exit_codes = @($samples.exit_code | Sort-Object -Unique)
        median_wall_ms = $times[[int][Math]::Floor($times.Count / 2)]
        min_wall_ms = $times[0]; max_wall_ms = $times[-1]
        flags = $case.Flags; diagnostics = $samples[0].diagnostics
    }
}
[pscustomobject]@{
    measured_at_utc = [DateTime]::UtcNow.ToString('o'); java_exe = $JavaExe
    repetitions = $Repetitions; workload = 'java -version; no application/JIT workload'
    measurement = 'PowerShell Start-Process Hidden/Wait including process supervision and file redirection'
    warmup = $warmup; summary = @($summary); samples = $rows
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $outputDir 'results.json') -Encoding UTF8
$summary | Select-Object name,median_wall_ms,min_wall_ms,max_wall_ms,@{n='exit_codes';e={$_.exit_codes -join ','}} | Format-Table -AutoSize
