param(
    [ValidatePattern('^[A-Za-z0-9_]{1,16}$')]
    [string]$PlayerName = 'Steve',
    [ValidatePattern('^$|^[1-9][0-9]*[mMgG]$')]
    [string]$MinMem = '',
    [ValidatePattern('^$|^[1-9][0-9]*[mMgG]$')]
    [string]$MaxMem = '',
    [string]$JavaExe = '',
    [switch]$NoPreflight,
    [switch]$Wait,
    [switch]$VisibleWindow,
    [string]$LogOut = '',
    [switch]$DryRun,
    [ValidateSet('auto', 'low', 'low60', 'balanced', 'high')]
    [string]$Profile = 'auto',
    [ValidateSet('auto', 'g1', 'zgc')]
    [string]$GC = 'auto',
    [switch]$LowEndGraphics,
    [switch]$NoAOT,
    [switch]$RecordAOT,
    [string[]]$ExtraJvmArgs = @()
)

$ErrorActionPreference = 'Stop'
if (-not $PSBoundParameters.ContainsKey('PlayerName') -and $env:GC112_PLAYER_NAME) {
    $PlayerName = $env:GC112_PLAYER_NAME
}
if ($PlayerName -notmatch '^[A-Za-z0-9_]{1,16}$') {
    throw 'PlayerName / GC112_PLAYER_NAME must contain 1-16 ASCII letters, digits or underscores.'
}
$root = Split-Path $PSScriptRoot -Parent
$instance = Join-Path $root 'instance'
if (-not (Test-Path -LiteralPath $instance -PathType Container)) {
    $workspaceInstance = Join-Path $root '.cache\greedycraft-1.12.2-cleanroom'
    if (Test-Path -LiteralPath $workspaceInstance -PathType Container) { $instance = $workspaceInstance }
}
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
    $process = [Diagnostics.Process]::new()
    $process.StartInfo.FileName = $exe
    $process.StartInfo.Arguments = '-version'
    $process.StartInfo.UseShellExecute = $false
    $process.StartInfo.CreateNoWindow = $true
    $process.StartInfo.RedirectStandardOutput = $true
    $process.StartInfo.RedirectStandardError = $true
    $started = $false
    try {
        [void]$process.Start()
        $started = $true
        # Drain both streams concurrently; neither Java nor a broken candidate may block startup.
        $stdout = $process.StandardOutput.ReadToEndAsync()
        $stderr = $process.StandardError.ReadToEndAsync()
        if (-not $process.WaitForExit(10000)) {
            if (-not $process.HasExited) { $process.Kill() }
            [void]$process.WaitForExit(1000)
            return
        }
        if (-not [Threading.Tasks.Task]::WaitAll([Threading.Tasks.Task[]]@($stdout, $stderr), 1000)) { return }
        $versionOutput = $stdout.Result + "`n" + $stderr.Result
        if ($process.ExitCode -eq 0 -and $versionOutput -match '(?m)^(?:openjdk|java) version "(\d+)([^"]*)"') {
            return [version]::new([int]$Matches[1], 0)
        }
    } catch {
        $failure = $_.Exception
        while ($failure.InnerException) { $failure = $failure.InnerException }
        if (-not $started -and ($failure -is [UnauthorizedAccessException] -or
                ($failure -is [ComponentModel.Win32Exception] -and $failure.NativeErrorCode -eq 5))) {
            # Managed Windows sandboxes can deny .NET's redirected pipes. Read the same image's
            # version resource in that case, without creating files or running another shell.
            $versionInfo = [Diagnostics.FileVersionInfo]::GetVersionInfo($exe)
            if ($versionInfo.ProductMajorPart -gt 0 -and $versionInfo.ProductMajorPart -eq $versionInfo.FileMajorPart) {
                return [version]::new($versionInfo.ProductMajorPart, 0)
            }
        }
    } finally {
        $process.Dispose()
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
$aotOverride = @($ExtraJvmArgs | Where-Object { $_ -match '^-XX:[+-]?AOT|^-Xshare:' }).Count -gt 0
if ($RecordAOT -and ($NoAOT -or $aotOverride)) {
    throw '-RecordAOT cannot be combined with -NoAOT, explicit AOT flags, or -Xshare overrides.'
}
if ($RecordAOT -and $javaMajor -lt 25) { throw '-RecordAOT requires Java 25 or newer.' }
$classpathFile = Join-Path $instance 'classpath.txt'
$natives = Join-Path $instance 'natives'
foreach ($path in @($classpathFile, "$instance\assets\indexes\1.12.json")) {
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw "Missing instance file: $path" }
}
foreach ($path in @($game, $natives)) {
    if (-not (Test-Path -LiteralPath $path -PathType Container)) { throw "Missing instance directory: $path" }
}

function Read-GraphicsFile([string]$path) {
    # All overrides are ASCII. Preserve BOMs and leave other bytes intact in files without a BOM.
    $encoding = [Text.Encoding]::GetEncoding(28591)
    $original = ''
    if ([IO.File]::Exists($path)) {
        $reader = [IO.StreamReader]::new($path, $encoding, $true)
        try {
            $original = $reader.ReadToEnd()
            $encoding = $reader.CurrentEncoding
        } finally {
            $reader.Dispose()
        }
    }
    [pscustomobject]@{ Text = $original; Encoding = $encoding }
}

function Write-GraphicsFile([string]$path, [string]$text, [Text.Encoding]$encoding) {
    [void][IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($path))
    $pending = "$path.$([guid]::NewGuid().ToString('N')).tmp"
    try {
        [IO.File]::WriteAllText($pending, $text, $encoding)
        if ([IO.File]::Exists($path)) {
            [IO.File]::Replace($pending, $path, [System.Management.Automation.Language.NullString]::Value, $true)
        } else {
            [IO.File]::Move($pending, $path)
        }
    } finally {
        [IO.File]::Delete($pending)
    }
}

function Update-PbrSelection([string]$text, [string]$standard, [bool]$restore) {
    $line = '(?m)^resourcePacks:(?<json>[^\r\n]*)'
    $current = [regex]::Match($text, $line).Groups['json']
    if (-not $current.Success) { return $text }
    # Preserve original tokens, including escaped Unicode or quotes.
    $token = '"(?:[^"\\\x00-\x1f]|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*"'
    $array = "^\s*\[\s*(?:$token(?:\s*,\s*$token)*)?\s*\]\s*$"
    if ($current.Value -notmatch $array) { return $text }
    $pbr = '^Default Improved PBR 1\.12.*\.zip$'
    $tokens = [Collections.Generic.List[string]]::new()
    $names = [Collections.Generic.List[string]]::new()
    $changed = $false
    foreach ($entry in [regex]::Matches($current.Value, $token)) {
        $name = ConvertFrom-Json -InputObject $entry.Value
        if (-not $restore -and $name -match $pbr) { $changed = $true; continue }
        $names.Add($name)
        $tokens.Add($entry.Value)
    }
    if ($restore) {
        $saved = [regex]::Match($standard, $line).Groups['json'].Value
        if ($saved -notmatch $array) { return $text }
        $at = 0
        foreach ($entry in [regex]::Matches($saved, $token)) {
            $name = ConvertFrom-Json -InputObject $entry.Value
            $index = $names.IndexOf($name)
            if ($index -ge 0) { $at = $index + 1 }
            elseif ($name -match $pbr) {
                $names.Insert($at, $name)
                $tokens.Insert($at, $entry.Value)
                $at++
                $changed = $true
            }
        }
    }
    if (-not $changed) { return $text }
    $text.Remove($current.Index, $current.Length).Insert($current.Index, '[' + ($tokens -join ',') + ']')
}

function Set-GraphicsOptions([string]$relativePath, [string]$separator, [string[]]$settings, [string]$section = '',
                             [switch]$RemovePbrPacks, [switch]$Restore, [string]$StandardText) {
    $path = Join-Path $game $relativePath
    $document = Read-GraphicsFile $path
    $original = $document.Text
    $newline = if ($original.Contains("`n") -and -not $original.Contains("`r`n")) { "`n" } else { [Environment]::NewLine }
    $text = $original
    if ($RemovePbrPacks) {
        $text = Update-PbrSelection $text $StandardText $Restore.IsPresent
    }
    if ($section) {
        $pattern = '(?ms)^[ \t]*' + [regex]::Escape($section) + '[ \t]*\{[^\r\n]*\r?\n(?<body>.*?)(?=^[ \t]*\})'
        $block = [regex]::Match($text, $pattern)
        $StandardText = [regex]::Match($StandardText, $pattern).Groups['body'].Value
        if (-not $block.Success) {
            if ($Restore) { return }
            if ($text -and -not $text.EndsWith("`n")) { $text += $newline }
            $text += "$section {$newline}$newline"
            $block = [regex]::Match($text, $pattern)
        }
        $span = $block.Groups['body']
        $body = $span.Value
    } else {
        $body = $text
    }
    foreach ($setting in $settings) {
        $key = $setting.Substring(0, $setting.IndexOf($separator))
        $pattern = '(?m)^([ \t]*)' + [regex]::Escape($key) + '[ \t]*' + $separator + '[^\r\n]*'
        if ($Restore) {
            $current = [regex]::Match($body, $pattern)
            if (-not $current.Success -or $current.Value.TrimStart() -cne $setting) { continue }
            $saved = [regex]::Match($StandardText, $pattern)
            if ($saved.Success) {
                $body = $body.Remove($current.Index, $current.Length).Insert($current.Index, $saved.Value)
            } else {
                $body = [regex]::Replace($body, $pattern + '(?:\r?\n|$)', '')
            }
        } elseif ([regex]::IsMatch($body, $pattern)) {
            $body = [regex]::Replace($body, $pattern, '$1' + $setting)
        } else {
            if ($body -and -not $body.EndsWith("`n")) { $body += $newline }
            if ($section) { $body += '    ' }
            $body += $setting + $newline
        }
    }
    if ($section) { $text = $text.Remove($span.Index, $span.Length).Insert($span.Index, $body) } else { $text = $body }
    if ($text -ceq $original) { return }

    $atlasInputs = switch ($relativePath) {
        'options.txt' { '(?m)^(?:mipmapLevels|resourcePacks):[^\r\n]*' }
        # OptiFine mode 3 disables connected-texture sprite registration.
        'optionsof.txt' { '(?m)^ofConnectedTextures:3\r?$' }
    }
    if ($atlasInputs -and (([regex]::Matches($original, $atlasInputs).Value -join "`n") -cne
                           ([regex]::Matches($text, $atlasInputs).Value -join "`n"))) {
        $cache = Join-Path $game 'config\stellarcore_stitcher_cache_vanilla.dat'
        if ([IO.File]::Exists($cache)) { [IO.File]::Delete($cache) }
    }

    Write-GraphicsFile $path $text $document.Encoding
}

function New-StandardGraphicsBackup($gameFolder, $backup, $files) {
    # Publish a complete backup before changing any settings, even on simultaneous launches.
    $staging = Join-Path $gameFolder ('.config-backup-standard-' + [guid]::NewGuid().ToString('N'))
    $stagingConfig = Join-Path $staging 'config'
    try {
        [void][IO.Directory]::CreateDirectory($stagingConfig)
        foreach ($file in $files) {
            $source = Join-Path $gameFolder $file
            if ([IO.File]::Exists($source)) { [IO.File]::Copy($source, (Join-Path $staging $file)) }
        }
        try { [IO.Directory]::Move($staging, $backup) } catch [IO.IOException] {
            if (-not [IO.Directory]::Exists($backup)) { throw }
        }
    } finally {
        if ([IO.Directory]::Exists($staging)) {
            foreach ($file in $files) { [IO.File]::Delete((Join-Path $staging $file)) }
            if ([IO.Directory]::Exists($stagingConfig)) { [IO.Directory]::Delete($stagingConfig) }
            [IO.Directory]::Delete($staging)
        }
    }
}

function Set-GraphicsPreset([bool]$Low, [int]$LowCap = 260) {
    $files = @('options.txt', 'optionsof.txt', 'optionsshaders.txt', 'config\betterfoliage.cfg')
    $gameFolder = (Get-Item -LiteralPath $game).FullName
    $backup = Join-Path $gameFolder 'config-backup-standard'
    $legacy = [IO.Directory]::Exists($backup)
    if (-not $legacy) {
        if (-not $Low) { return }
        New-StandardGraphicsBackup $gameFolder $backup $files
    }
    $state = Join-Path $backup 'profile-state.json'
    $lock = [IO.File]::Open((Join-Path $backup 'profile.lock'), 'OpenOrCreate', 'ReadWrite', 'None')
    try {
        $snapshot = $null
        $source = $gameFolder
        if ([IO.File]::Exists($state)) {
            $snapshot = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($state))
        } elseif ($legacy -and [IO.File]::Exists((Join-Path $backup 'options.txt'))) {
            # Old versions leave an unmarked backup even after manual restoration.
            $options = (Read-GraphicsFile (Join-Path $gameFolder 'options.txt')).Text
            $optifine = (Read-GraphicsFile (Join-Path $gameFolder 'optionsof.txt')).Text
            if ($options -match '(?m)^mipmapLevels:0\r?$' -and $options -match '(?m)^fancyGraphics:false\r?$' -and
                $options -match '(?m)^particles:2\r?$' -and $optifine -match '(?m)^ofCustomSky:false\r?$') {
                $source = $backup
            }
        }
        $utf8 = [Text.UTF8Encoding]::new($false)
        if (-not $snapshot -and ($Low -or $source -eq $backup)) {
            $snapshot = [pscustomobject]@{}
            foreach ($file in $files) {
                $snapshot | Add-Member -NotePropertyName $file -NotePropertyValue (Read-GraphicsFile (Join-Path $source $file)).Text
            }
            Write-GraphicsFile $state (ConvertTo-Json -InputObject $snapshot -Compress) $utf8
        }
        if (-not $snapshot) {
            if (-not [IO.File]::Exists($state)) { Write-GraphicsFile $state 'null' $utf8 }
            return
        }

        $restore = -not $Low
        # Snapshots from older launchers always applied the unlimited setting (260).
        $appliedCap = if ($snapshot.lowFrameLimit) { [int]$snapshot.lowFrameLimit } else { 260 }
        if ($Low -and $LowCap -ne $appliedCap) {
            # Restore the old override before recording the new one, so interruption is recoverable.
            Set-GraphicsOptions 'options.txt' ':' @("maxFps:$appliedCap") -Restore -StandardText $snapshot.'options.txt'
            $snapshot | Add-Member -NotePropertyName lowFrameLimit -NotePropertyValue $LowCap -Force
            Write-GraphicsFile $state (ConvertTo-Json -InputObject $snapshot -Compress) $utf8
            $appliedCap = $LowCap
        }
        Set-GraphicsOptions 'optionsshaders.txt' '=' @('shaderPack=OFF', 'normalMapEnabled=false', 'specularMapEnabled=false') -Restore:$restore -StandardText $snapshot.'optionsshaders.txt'
        Set-GraphicsOptions 'options.txt' ':' @(
            'renderDistance:6', "maxFps:$appliedCap", 'enableVsync:false', 'mipmapLevels:0', 'fancyGraphics:false',
            'entityShadows:false', 'particles:2', 'ao:0'
        ) -RemovePbrPacks -Restore:$restore -StandardText $snapshot.'options.txt'
        Set-GraphicsOptions 'optionsof.txt' ':' @(
            'ofRenderDistanceChunks:6', 'ofDynamicLights:3', 'ofConnectedTextures:2', 'ofBetterGrass:3',
            'ofTrees:1', 'ofRain:1', 'ofCustomSky:false', 'ofChunkUpdates:2', 'ofChunkUpdatesDynamic:true',
            'ofLazyChunkLoading:false', 'ofSmoothWorld:false'
        ) -Restore:$restore -StandardText $snapshot.'optionsof.txt'
        Set-GraphicsOptions 'config\betterfoliage.cfg' '=' @('B:enabled=false') 'global' -Restore:$restore -StandardText $snapshot.'config\betterfoliage.cfg'
        if (-not $Low) { Write-GraphicsFile $state 'null' $utf8 }
    } finally {
        $lock.Dispose()
    }
}

function ConvertTo-HeapMiB([string]$size) {
    $amount = [long]$size.Substring(0, $size.Length - 1)
    if ($size -like '*G') { return $amount * 1024 }
    return $amount
}

$ramBytes = try {
    Add-Type -AssemblyName Microsoft.VisualBasic -ErrorAction Stop
    (New-Object Microsoft.VisualBasic.Devices.ComputerInfo).TotalPhysicalMemory
} catch {
    try { (Get-CimInstance Win32_ComputerSystem -ErrorAction SilentlyContinue).TotalPhysicalMemory } catch { $null }
}
$ramGiB = if ($ramBytes -gt 0) { $ramBytes / 1GB } else { 16 }
$effectiveProfile = $Profile.ToLowerInvariant()
$lowCap = 260
if ($effectiveProfile -eq 'low60') {
    $lowCap = 60
    $effectiveProfile = 'low'
}
if ($effectiveProfile -eq 'auto') {
    $effectiveProfile = if ($ramGiB -le 10.5) { 'low' } else { 'balanced' }
}
$defaultMin, $defaultMax = if ($effectiveProfile -eq 'high' -and $ramGiB -gt 10.5) {
    '4G', '10G'
} elseif ($effectiveProfile -eq 'balanced') {
    # Allow generous headroom for shaders and higher render distance (8G on >=20 GiB hosts, 6G on 12-20 GiB)
    # while tight G1 uncommit + live-heap compaction keeps standard 6-chunk no-shader WS around <= 6.0 GiB.
    if ($ramGiB -ge 20) { '2048M', '8192M' } else { '2048M', '6144M' }
} else {
    '1536M', '5G'
}
if (-not $MinMem) { $MinMem = $defaultMin }
if (-not $MaxMem) { $MaxMem = $defaultMax }
$minMemMiB = ConvertTo-HeapMiB $MinMem
$maxMemMiB = ConvertTo-HeapMiB $MaxMem
if ($minMemMiB -gt $maxMemMiB) { throw "Invalid heap range: -MinMem $MinMem exceeds -MaxMem $MaxMem." }
$effectiveGC = $GC.ToLowerInvariant()
if ($effectiveGC -eq 'auto') {
    $effectiveGC = if ($effectiveProfile -eq 'high' -and $maxMemMiB -ge 9216) { 'zgc' } else { 'g1' }
}
$ramNote = if (-not $ramBytes) { ' (fallback)' } else { '' }
Write-Host ('Host RAM {0:N1} GiB{1} | Profile={2} | GC={3} | -Xms{4} -Xmx{5}' -f $ramGiB, $ramNote, $effectiveProfile, $effectiveGC, $MinMem, $MaxMem)
if ($lowCap -eq 60) { Write-Host 'Low graphics frame limit: 60 FPS' }

# Relative class paths keep the Windows command line short even under a long checkout path.
$classpath = foreach ($entry in (Get-Content -LiteralPath $classpathFile -Encoding UTF8)) {
    if ($entry.Trim()) {
        if (-not [IO.File]::Exists([IO.Path]::Combine($instance, $entry))) {
            throw "Missing classpath entry: $entry"
        }
        '../' + $entry.Replace('\', '/')
    }
}
if (-not $classpath) { throw "Empty classpath: $classpathFile" }

$preflight = $null
if (-not $NoPreflight) {
    foreach ($relative in @('bin\gc112-preflight.exe', 'crates\gc112-native\target\release\gc112-preflight.exe',
            'native\crates\gc112-native\target\release\gc112-preflight.exe', 'native\target\release\gc112-preflight.exe')) {
        $path = Join-Path $root $relative
        if (Test-Path -LiteralPath $path -PathType Leaf) {
            $preflight = $path
            break
        }
    }
    if (-not $preflight) { throw 'Missing gc112-preflight.exe in bin or the native crate release directories.' }
    if (-not $DryRun) {
        $preflightCacheDir = Join-Path $instance 'cleanroom-cache\preflight-cache'
        [void][IO.Directory]::CreateDirectory($preflightCacheDir)
        & $preflight --game-dir $game --cache-dir $preflightCacheDir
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
$jvmArgs = @(
    "-Xms$MinMem", "-Xmx$MaxMem"
    # Heap and direct-buffer limits do not cap total JVM, native or graphics memory.
    if ($effectiveProfile -eq 'balanced') { '-XX:MaxDirectMemorySize=1024M' }
    elseif ($effectiveProfile -ne 'high') { '-XX:MaxDirectMemorySize=512M' }
    if ($effectiveGC -eq 'g1' -or $javaMajor -eq 24) { '-XX:+UnlockExperimentalVMOptions' }
    if ($effectiveGC -eq 'g1') {
        $cpuCount = [Math]::Max(2, [Environment]::ProcessorCount)
        if ($effectiveProfile -eq 'low') {
            $ciThreads = [Math]::Min(4, $cpuCount)
            $parGc = [Math]::Min(6, $cpuCount)
            $refineGc = [Math]::Min(4, $parGc)
            '-XX:ReservedCodeCacheSize=160M'
        } elseif ($effectiveProfile -eq 'balanced') {
            $ciThreads = [Math]::Min(8, $cpuCount)
            $parGc = [Math]::Min(8, $cpuCount)
            $refineGc = [Math]::Min(6, $parGc)
            '-XX:ReservedCodeCacheSize=128M'
        } else {
            $ciThreads = [Math]::Min(8, $cpuCount)
            $parGc = [Math]::Min(8, $cpuCount)
            $refineGc = [Math]::Min(6, $parGc)
            '-XX:ReservedCodeCacheSize=192M'
        }
        $concGc = [Math]::Max(1, [Math]::Min(2, [int][Math]::Floor($parGc / 2)))
        $regionSize = if ($effectiveProfile -eq 'balanced' -or $maxMemMiB -le 6144) { '8M' } else { '16M' }
        "-XX:CICompilerCount=$ciThreads", "-XX:ParallelGCThreads=$parGc", "-XX:ConcGCThreads=$concGc", "-XX:G1ConcRefinementThreads=$refineGc"
        '-XX:+UseG1GC', '-XX:+UseCompressedOops', '-XX:+ParallelRefProcEnabled', '-XX:+ExplicitGCInvokesConcurrent'
        if ($effectiveProfile -eq 'high') {
            '-XX:MinHeapFreeRatio=10', '-XX:MaxHeapFreeRatio=25', '-XX:G1PeriodicGCInterval=30000'
        } elseif ($effectiveProfile -eq 'balanced') {
            '-XX:MinHeapFreeRatio=5', '-XX:MaxHeapFreeRatio=10',
            '-XX:SoftRefLRUPolicyMSPerMB=25', '-XX:G1ExpandByPercentOfAvailable=5',
            '-XX:-ShrinkHeapInSteps', '-XX:GCTimeRatio=6'
            if ($javaMajor -ge 25) {
                '-XX:G1TimeBasedEvaluationIntervalMillis=45000', '-XX:G1UncommitDelayMillis=20000'
            }
        } else {
            '-XX:MinHeapFreeRatio=5', '-XX:MaxHeapFreeRatio=15', '-XX:G1PeriodicGCInterval=20000',
            '-XX:+G1PeriodicGCInvokesConcurrent', '-XX:G1PeriodicGCSystemLoadThreshold=0'
        }
        if ($effectiveProfile -eq 'balanced') { '-XX:MaxGCPauseMillis=50' } else { '-XX:MaxGCPauseMillis=45' }, "-XX:G1HeapRegionSize=$regionSize"
        if ($effectiveProfile -eq 'balanced') { '-XX:G1MaxNewSizePercent=16', '-XX:G1HeapWastePercent=5', '-XX:G1ReservePercent=6', '-XX:InitiatingHeapOccupancyPercent=45' }
        else { '-XX:G1MaxNewSizePercent=40', '-XX:G1ReservePercent=15', '-XX:InitiatingHeapOccupancyPercent=45' }
        if ($effectiveProfile -eq 'balanced') { '-XX:MinMetaspaceFreeRatio=8', '-XX:MaxMetaspaceFreeRatio=20' }
        else { '-XX:MinMetaspaceFreeRatio=15', '-XX:MaxMetaspaceFreeRatio=30' }
    } else {
        '-XX:+UseZGC', '-XX:+ZUncommit'
        if ($effectiveProfile -eq 'balanced') {
            '-XX:ZUncommitDelay=15', '-XX:ReservedCodeCacheSize=160M'
            $softMaxMiB = [Math]::Max($minMemMiB, [Math]::Min(3584, $maxMemMiB))
            "-XX:SoftMaxHeapSize=$($softMaxMiB)M"
        } else {
            '-XX:ZUncommitDelay=30'
        }
        if ($effectiveProfile -ne 'balanced' -and $maxMemMiB -ge 5120) {
            $headroom = if ($maxMemMiB -ge 9216) { 2048 } else { 1024 }
            $softMaxMiB = [Math]::Max($minMemMiB, $maxMemMiB - $headroom)
            "-XX:SoftMaxHeapSize=$($softMaxMiB)M"
        }
    }
    if ($javaMajor -ge 24) { '-XX:+UseCompactObjectHeaders' }
    '-XX:+UseStringDeduplication',
    '--enable-native-access=ALL-UNNAMED',
    '-Djava.io.tmpdir=../tmp', '-Djava.library.path=../natives',
    '-Dcleanroom.cache.root.global=../cleanroom-cache', '-Dcleanroom.cache.offline=true'
    # Bound legacy URLConnection calls that do not set their own socket timeouts.
    '-Dsun.net.client.defaultConnectTimeout=2000', '-Dsun.net.client.defaultReadTimeout=2000'
    # Cleanroom defaults to writing per-class DEBUG and per-event TRACE messages to disk.
    # ExtraJvmArgs can restore trace when diagnosing a mod.
    '-Dforge.logging.debugFile.level=info'
    # latest.log keeps the full INFO stream. Redirection uses the same console level as a normal launch.
    '-Dforge.logging.console.level=warn'
    foreach ($arg in $ExtraJvmArgs) {
        if (-not [string]::IsNullOrWhiteSpace($arg)) { $arg }
    }
    '-cp', ($classpath -join ';'), 'top.outlands.foundation.boot.Foundation'
)

function Get-AotFingerprint {
    $parts = [Collections.Generic.List[string]]::new()
    $parts.Add('gc112-aot-v2')
    foreach ($name in @('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS')) {
        $parts.Add($name + '=' + [Environment]::GetEnvironmentVariable($name))
    }
    # Record order, paths, sizes and UTC timestamps. This avoids re-hashing several GiB
    # of mods on every launch; HotSpot also validates its archived class sources.
    $jdkRoot = Split-Path (Split-Path $java -Parent) -Parent
    $dependencies = @($java, (Join-Path $jdkRoot 'release'), (Join-Path $jdkRoot 'lib/modules'),
        (Join-Path $jdkRoot 'bin/server/jvm.dll'), $PSCommandPath, $classpathFile)
    $dependencies += @($classpath | ForEach-Object { [IO.Path]::GetFullPath((Join-Path $game $_)) })
    foreach ($directory in @('mods', 'coremods')) {
        $folder = Join-Path $game $directory
        if (Test-Path -LiteralPath $folder -PathType Container) {
            $dependencies += @(Get-ChildItem -LiteralPath $folder -File -Recurse | Where-Object {
                $_.Extension -in @('.jar', '.zip')
            } | Sort-Object FullName | ForEach-Object { $_.FullName })
        }
    }
    foreach ($path in $dependencies) {
        $file = Get-Item -LiteralPath $path -ErrorAction SilentlyContinue
        if ($file -and -not $file.PSIsContainer) {
            $parts.Add(('{0}|{1}|{2}' -f $file.FullName, $file.Length, $file.LastWriteTimeUtc.Ticks))
        } else { $parts.Add('missing|' + $path) }
    }
    foreach ($arg in $jvmArgs) {
        # JFR output names, diagnostics, and class-cache property args do not change archived class compatibility.
        if ($arg -notmatch '^-XX:(StartFlightRecording|FlightRecorderOptions)=|^-Xlog:|^-Dforge\.logging[.]|^-Dgc112\.classCache\.') {
            $parts.Add($arg)
        }
    }
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($parts -join [char]0)))).Replace('-', '').ToLowerInvariant()
    } finally { $sha.Dispose() }
}

if (-not $DryRun) { Set-GraphicsPreset ($effectiveProfile -eq 'low' -or $LowEndGraphics) $lowCap }
$aotRecordPath = $null
$aotFingerprint = $null
$cachedAotFingerprint = if (-not $DryRun) { Get-AotFingerprint } else { $null }
if ($cachedAotFingerprint) {
    $ccParts = [Collections.Generic.List[string]]::new()
    $ccParts.Add($cachedAotFingerprint)
    foreach ($cfgRel in @('config\foamfix.cfg', 'config\stellar_core.cfg', 'config\betterfps.json')) {
        $cfgPath = Join-Path $game $cfgRel
        if ([IO.File]::Exists($cfgPath)) {
            $cfgSha = [Security.Cryptography.SHA256]::Create()
            try {
                $cfgDigest = [BitConverter]::ToString($cfgSha.ComputeHash([IO.File]::ReadAllBytes($cfgPath))).Replace('-', '').ToLowerInvariant()
            } finally { $cfgSha.Dispose() }
            $ccParts.Add(('{0}|{1}' -f $cfgRel, $cfgDigest))
        }
    }
    $ccSha = [Security.Cryptography.SHA256]::Create()
    try {
        $classCacheFp = [BitConverter]::ToString($ccSha.ComputeHash([Text.Encoding]::UTF8.GetBytes(($ccParts -join [char]0)))).Replace('-', '').ToLowerInvariant()
    } finally { $ccSha.Dispose() }
    $jvmArgs = @('-Dgc112.classCache.dir=../cleanroom-cache', "-Dgc112.classCache.fingerprint=$classCacheFp", '-Dgc112.classCache.disableMmap=true') + $jvmArgs
}
if ($javaMajor -ge 25 -and -not $NoAOT -and -not $aotOverride) {
    $aotName = "aot-$effectiveProfile-$effectiveGC-$($maxMemMiB)m.aot"
    $aotFull = Join-Path $cleanroomCache $aotName
    $aotManifest = "$aotFull.json"
    if ($RecordAOT) {
        # One-step Java 25 recording assembles the cache when the application exits.
        # A failed/interrupted training run leaves the previous published cache intact.
        $aotRecordName = "aot-$effectiveProfile-$effectiveGC-$($maxMemMiB)m-recording-$PID.aot"
        $aotRecordPath = Join-Path $cleanroomCache $aotRecordName
        $aotFingerprint = if ($cachedAotFingerprint) { $cachedAotFingerprint } else { Get-AotFingerprint }
        $jvmArgs = @("-XX:AOTCacheOutput=../cleanroom-cache/$aotRecordName", "-Xlog:aot=error") + $jvmArgs
        $Wait = $true
        Write-Host "AOT recording: $aotFull | exit Minecraft normally to finish cache creation"
    } elseif ([IO.File]::Exists($aotFull) -and [IO.File]::Exists($aotManifest)) {
        $fresh = $false
        try {
            $saved = ConvertFrom-Json -InputObject ([IO.File]::ReadAllText($aotManifest))
            $cacheFile = Get-Item -LiteralPath $aotFull
            $currentFp = if ($cachedAotFingerprint) { $cachedAotFingerprint } else { Get-AotFingerprint }
            $fresh = $saved.version -eq 2 -and $cacheFile.Length -gt 0 -and
                $cacheFile.Length -eq $saved.cacheLength -and
                $cacheFile.LastWriteTimeUtc.Ticks -eq $saved.cacheWriteTimeUtcTicks -and
                $saved.fingerprint -eq $currentFp
        } catch { $fresh = $false }
        if ($fresh) {
            $jvmArgs = @('-XX:AOTMode=auto', "-XX:AOTCache=../cleanroom-cache/$aotName") + $jvmArgs
            Write-Host "AOT cache: $aotName"
        } else { Write-Host "AOT cache is stale: $aotName | use -RecordAOT to refresh" }
    }
}
$gameArgs = @(
    '--username', $PlayerName, '--version', 'Cleanroom-0.7.16-alpha',
    '--gameDir', $game, '--assetsDir', "$instance\assets", '--assetIndex', '1.12',
    '--uuid', $uuid, '--accessToken', '0', '--userType', 'legacy',
    '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
    '--versionType', 'Cleanroom'
)
function ConvertTo-NativeArgument([string]$value) {
    if ($value -and $value -notmatch '[\s"]') { return $value }
    # Start-Process joins ArgumentList into a Windows command line in both PS 5.1 and PS 7.
    # Escape quotes and double any backslashes immediately before a quote or the closing quote.
    $escaped = [regex]::Replace($value, '(\\*)"', '$1$1\"')
    '"' + [regex]::Replace($escaped, '(\\+)$', '$1$1') + '"'
}
$launch = @{
    FilePath = $java
    WorkingDirectory = $game
    ArgumentList = ($jvmArgs + $gameArgs) | ForEach-Object {
        ConvertTo-NativeArgument $_
    }
    PassThru = $true
}
if ($LogOut) {
    $logPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($LogOut)
    $launch.RedirectStandardOutput = $logPath
    $launch.RedirectStandardError = "$logPath.stderr.log"
    if (-not $VisibleWindow) { $launch.NoNewWindow = $true }
} elseif ($Wait -and -not $VisibleWindow) {
    $launch.NoNewWindow = $true
}
if ($VisibleWindow) { $launch.WindowStyle = 'Normal' }
if ($DryRun) {
    Write-Output "Java $javaMajor ($java) | working directory: $game"
    Write-Output "Preflight: $preflight | skip on launch: $([bool]$NoPreflight)"
    Write-Output ('"{0}" {1}' -f $java, ($launch.ArgumentList -join ' '))
    exit 0
}
[void][IO.Directory]::CreateDirectory($tempDir)
[void][IO.Directory]::CreateDirectory($cleanroomCache)
if ($Wait) {
    # Windows PowerShell 5.1 retains the child exit code when Start-Process waits.
    $process = Start-Process @launch -Wait
    $exitCode = $process.ExitCode
    $process.Dispose()
    if ($null -eq $exitCode) { throw 'Java exited without an available process exit code.' }
    if ($RecordAOT) {
        $recorded = Get-Item -LiteralPath $aotRecordPath -ErrorAction SilentlyContinue
        # The fingerprint is based on the training JVM options, before inserting AOTCacheOutput.
        $jvmArgs = @($jvmArgs | Where-Object { $_ -notmatch '^-XX:AOTCacheOutput=|^-Xlog:aot=error$' })
        if ($exitCode -eq 0 -and $recorded -and $recorded.Length -gt 0 -and
                (Get-AotFingerprint) -eq $aotFingerprint) {
            Move-Item -LiteralPath $aotRecordPath -Destination $aotFull -Force
            $cacheFile = Get-Item -LiteralPath $aotFull
            $metadata = [ordered]@{
                version = 2; fingerprint = $aotFingerprint; cacheLength = $cacheFile.Length
                cacheWriteTimeUtcTicks = $cacheFile.LastWriteTimeUtc.Ticks
            } | ConvertTo-Json -Compress
            $stagedManifest = "$aotManifest.$PID.tmp"
            [IO.File]::WriteAllText($stagedManifest, $metadata, [Text.UTF8Encoding]::new($false))
            Move-Item -LiteralPath $stagedManifest -Destination $aotManifest -Force
            Write-Host "AOT cache published: $aotFull"
        } else {
            if ($recorded) { Remove-Item -LiteralPath $aotRecordPath -Force }
            Write-Warning 'AOT recording was not published: Java failed, no archive was produced, or training dependencies changed.'
        }
    }
    exit $exitCode
}
Start-Process @launch
