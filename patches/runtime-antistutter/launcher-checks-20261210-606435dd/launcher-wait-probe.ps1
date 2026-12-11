param([switch]$VisibleWindow,[switch]$UseLog)
$ErrorActionPreference='Stop'
$java=$env:ComSpec
$game=$PSScriptRoot
$jvmArgs=@('/d','/c','exit 37')
$gameArgs=@()
$Wait=$true
$DryRun=$false
$LogOut=if($UseLog){ Join-Path $PSScriptRoot ('launcher-wait-' + $PSVersionTable.PSEdition + '-' + [int]$VisibleWindow.IsPresent + '.log') }else{''}
$tempDir=Join-Path $PSScriptRoot 'launcher-tmp'
$cleanroomCache=Join-Path $PSScriptRoot 'launcher-cache'
$effectiveProfile='balanced'
$LowEndGraphics=$false
$lowCap=260
function Set-GraphicsPreset {}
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
Set-GraphicsPreset ($effectiveProfile -eq 'low' -or $LowEndGraphics) $lowCap
[void][IO.Directory]::CreateDirectory($tempDir)
[void][IO.Directory]::CreateDirectory($cleanroomCache)
if ($Wait) {
    # Windows PowerShell 5.1 retains the child exit code when Start-Process waits.
    $process = Start-Process @launch -Wait
    $exitCode = $process.ExitCode
    $process.Dispose()
    if ($null -eq $exitCode) { throw 'Java exited without an available process exit code.' }
    exit $exitCode
}
Start-Process @launch
