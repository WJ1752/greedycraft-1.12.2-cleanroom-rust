param(
    [ValidatePattern('^[A-Za-z0-9_]{1,16}$')]
    [string]$PlayerName = 'Wj0713',
    [ValidatePattern('^[1-9][0-9]*[mMgG]$')]
    [string]$MinMem = '4G',
    [ValidatePattern('^[1-9][0-9]*[mMgG]$')]
    [string]$MaxMem = '10G',
    [string]$JavaExe = '',
    [switch]$NoPreflight,
    [switch]$Wait,
    [string]$LogOut = '',
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$instance = Join-Path $root 'instance'
$game = Join-Path $instance 'game'

function Get-JavaCandidates {
    if ($JavaExe) { $JavaExe; return }
    if ($env:GC112_JAVA) { $env:GC112_JAVA }
    Join-Path $root 'runtime\java-25\bin\java.exe'
    if ($env:APPDATA) {
        Join-Path $env:APPDATA 'sunrise\launcher\minecraft\runtime\java-runtime-epsilon\windows-x64\java-runtime-epsilon\bin\java.exe'
    }
    if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' }
    foreach ($vendor in @('Microsoft', 'Eclipse Adoptium', 'Java')) {
        Get-ChildItem -Path "C:\Program Files\$vendor\jdk-25*" -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending | ForEach-Object { Join-Path $_.FullName 'bin\java.exe' }
    }
    (Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1).Source
}

function Get-JavaVersion([string]$exe) {
    $ErrorActionPreference = 'Continue'
    $versionOutput = & $exe -version 2>&1
    if ($LASTEXITCODE -eq 0 -and ($versionOutput -join "`n") -match '(?m)^(?:openjdk|java) version "(\d+)([^"]*)"') {
        return [version]::new([int]$Matches[1], 0)
    }
}

$java = $null
foreach ($candidate in (Get-JavaCandidates)) {
    if (-not $candidate -or -not (Test-Path -LiteralPath $candidate -PathType Leaf)) { continue }
    $exe = (Get-Item -LiteralPath $candidate).FullName
    $version = Get-JavaVersion $exe
    if ($version -and $version.Major -ge 21) {
        if (-not $java -or $version.Major -eq 25) {
            $java = $exe
            $javaMajor = $version.Major
        }
        if ($JavaExe -or $candidate -eq $env:GC112_JAVA -or $version.Major -eq 25) { break }
    }
}
if (-not $java) {
    throw '未找到可用的 Java 21+。请使用自带 runtime\java-25 的发行包，或安装 Microsoft OpenJDK / Temurin Java 25 LTS 后传入 -JavaExe 或设置 GC112_JAVA。 No usable Java 21+ found. Install Microsoft OpenJDK or Temurin Java 25 LTS and pass -JavaExe or set GC112_JAVA.'
}
$classpathFile = Join-Path $instance 'classpath.txt'
$natives = Join-Path $instance 'natives'
foreach ($path in @($classpathFile, "$instance\assets\indexes\1.12.json")) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing instance file: $path" }
}
foreach ($path in @($game, $natives)) {
    if (-not (Test-Path -LiteralPath $path -PathType Container)) { throw "Missing instance directory: $path" }
}

# Relative class paths keep the Windows command line short even under a long checkout path.
$classpath = foreach ($entry in (Get-Content -LiteralPath $classpathFile -Encoding UTF8)) {
    if ($entry.Trim()) {
        if (-not (Test-Path -LiteralPath (Join-Path $instance $entry) -PathType Leaf)) {
            throw "Missing classpath entry: $entry"
        }
        '../' + $entry.Replace('\', '/')
    }
}
if (-not $classpath) { throw "Empty classpath: $classpathFile" }

$preflight = $null
if ($DryRun -or -not $NoPreflight) {
    foreach ($relative in @('bin\gc112-preflight.exe', 'crates\gc112-native\target\release\gc112-preflight.exe')) {
        $path = Join-Path $root $relative
        if (Test-Path -LiteralPath $path -PathType Leaf) {
            $preflight = $path
            break
        }
    }
    if (-not $preflight) { throw 'Missing gc112-preflight.exe in bin or crates\gc112-native\target\release.' }
    if (-not $DryRun) {
        & $preflight --game-dir $game
        if ($LASTEXITCODE -ne 0) { throw "Preflight exited with code $LASTEXITCODE" }
    }
}

# Java's UUID.nameUUIDFromBytes("OfflinePlayer:" + name), in network byte order.
$md5 = [Security.Cryptography.MD5]::Create()
try {
    $bytes = $md5.ComputeHash([Text.Encoding]::UTF8.GetBytes("OfflinePlayer:$PlayerName"))
} finally {
    $md5.Dispose()
}
$bytes[6] = ($bytes[6] -band 15) -bor 48
$bytes[8] = ($bytes[8] -band 63) -bor 128
$uuid = [BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant()
$tempDir = Join-Path $instance 'tmp'
$cleanroomCache = Join-Path $instance 'cleanroom-cache'
$maxMemUnit = $MaxMem.Substring($MaxMem.Length - 1).ToUpperInvariant()
$maxMemMiB = if ($maxMemUnit -eq 'G') { [long]$MaxMem.Substring(0, $MaxMem.Length - 1) * 1024 } else { [long]$MaxMem.Substring(0, $MaxMem.Length - 1) }
$softMaxArg = if ($maxMemMiB -ge 9216) {
    "-XX:SoftMaxHeapSize=$($maxMemMiB - 2048)M"
} elseif ($maxMemMiB -ge 8192) {
    "-XX:SoftMaxHeapSize=$($maxMemMiB - 1024)M"
} else {
    $null
}
$jvmArgs = @(
    "-Xms$MinMem", "-Xmx$MaxMem"
    if ($softMaxArg) { $softMaxArg }
    '-XX:+UseZGC', '-XX:+ZUncommit', '-XX:ZUncommitDelay=60',
    '-XX:+UseCompactObjectHeaders', '-XX:+UseStringDeduplication', '-XX:+DisableExplicitGC',
    '--enable-native-access=ALL-UNNAMED',
    "-Djava.io.tmpdir=$tempDir", "-Djava.library.path=$natives",
    "-Dcleanroom.cache.root.global=$cleanroomCache", '-Dcleanroom.cache.offline=true',
    '-cp', ($classpath -join ';'), 'top.outlands.foundation.boot.Foundation'
)
$gameArgs = @(
    '--username', $PlayerName, '--version', 'Cleanroom-0.7.16-alpha',
    '--gameDir', $game, '--assetsDir', "$instance\assets", '--assetIndex', '1.12',
    '--uuid', $uuid, '--accessToken', '0', '--userType', 'legacy',
    '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
    '--versionType', 'Cleanroom'
)
$launch = @{
    FilePath = $java
    WorkingDirectory = $game
    ArgumentList = ($jvmArgs + $gameArgs) | ForEach-Object {
        if ($_ -match '\s') { '"' + $_ + '"' } else { $_ }
    }
    PassThru = $true
}
if ($LogOut) {
    $logPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($LogOut)
    $launch.RedirectStandardOutput = $logPath
    $launch.RedirectStandardError = "$logPath.stderr.log"
    $launch.NoNewWindow = $true
} elseif ($Wait) {
    $launch.NoNewWindow = $true
}
if ($DryRun) {
    Write-Output "Java $javaMajor ($java) | working directory: $game"
    Write-Output "Preflight: $preflight | skip on launch: $([bool]$NoPreflight)"
    Write-Output ('"{0}" {1}' -f $java, ($launch.ArgumentList -join ' '))
    exit 0
}
[void][IO.Directory]::CreateDirectory($tempDir)
$process = Start-Process @launch
if ($Wait) {
    $process.WaitForExit()
    exit $process.ExitCode
}
$process