param([switch]$Apply)
$ErrorActionPreference = 'Stop'
$taskRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../..'))
Set-Location -LiteralPath $taskRoot
$taskDir = 'patches/foamfix-dedup-presize'
$taskWork = "$taskDir/.work"
$taskJar = 'instance/game/mods/foamfix-0.10.14-1.12.2.jar'
$taskJdk = Join-Path $env:APPDATA 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
New-Item -ItemType Directory -Force -Path "$taskWork/tools","$taskWork/classes" | Out-Null
$taskBefore = "$taskWork/before.jar"
if (!(Test-Path -LiteralPath $taskBefore)) {
    Copy-Item -LiteralPath $taskJar -Destination $taskBefore
}
$taskBaselineHash = (Get-FileHash -LiteralPath $taskBefore -Algorithm SHA256).Hash
$taskCurrentHash = (Get-FileHash -LiteralPath $taskJar -Algorithm SHA256).Hash
$taskPreviousHash = if (Test-Path -LiteralPath "$taskDir/verification.json") {
    (Get-Content -Raw -LiteralPath "$taskDir/verification.json" | ConvertFrom-Json).patched_sha256
} else { '' }
if ($taskCurrentHash -ne $taskBaselineHash -and $taskCurrentHash -ne $taskPreviousHash) {
    throw 'Current JAR differs from baseline and previous verified patch; preserve it and use a fresh work directory.'
}

function Invoke-TaskJava($tool, $arguments, $log) {
    $taskProcess = Start-Process -FilePath "$taskJdk/$tool.exe" -ArgumentList $arguments -Wait -NoNewWindow -PassThru -RedirectStandardOutput "$taskWork/$log.out" -RedirectStandardError "$taskWork/$log.err"
    Get-Content -LiteralPath "$taskWork/$log.out"
    if ($taskProcess.ExitCode -ne 0) {
        Get-Content -LiteralPath "$taskWork/$log.err"
        throw "$tool failed: $($taskProcess.ExitCode)"
    }
}

$taskAsm = Get-ChildItem -LiteralPath instance/libraries/org/ow2/asm -Recurse -Filter '*9.10.1.jar'
if ($taskAsm.Count -lt 4) { throw 'ASM 9.10.1 dependencies missing' }
$taskGuava = 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar'
$taskCp = ($taskAsm.FullName + (Join-Path $taskRoot $taskGuava)) -join ';'
Invoke-TaskJava 'javap' @('-c','-p','-classpath',$taskBefore,'pl.asie.foamfix.client.deduplicator.Deduplicator') 'before-javap' | Out-Null
# These are build/test tools only. No new runtime class is injected; major 52 is verified.
Invoke-TaskJava 'javac' @('--release','25','-cp',"`"$taskCp`"",'-d',"$taskWork/tools",'patches/JeiFoamPatchIO.java',"$taskDir/PatchDedupPreSize.java","$taskDir/VerifyDedupPreSize.java") 'compile'
Invoke-TaskJava 'java' @('-cp',"`"$taskCp;$taskWork/tools`"",'PatchDedupPreSize',$taskBefore,"$taskWork/classes") 'patch'
python "$taskDir/raw_jar.py" $taskBefore "$taskWork/classes/pl/asie/foamfix/client/deduplicator/Deduplicator.class" "$taskWork/patched.jar" "$taskWork/entry-audit.json"
if ($LASTEXITCODE -ne 0) { throw 'JAR packaging/entry audit failed' }
Invoke-TaskJava 'java' @('-Xms512m','-Xmx1g','-Xverify:all','--add-opens=java.base/java.util=ALL-UNNAMED','-cp',"`"$taskCp;$taskWork/tools`"",'VerifyDedupPreSize',$taskBefore,"$taskWork/patched.jar","$taskDir/results.json") 'verify'
Invoke-TaskJava 'javap' @('-c','-p','-classpath',"$taskWork/patched.jar",'pl.asie.foamfix.client.deduplicator.Deduplicator') 'after-javap' | Out-Null
$taskAudit = Get-Content -Raw -LiteralPath "$taskWork/entry-audit.json" | ConvertFrom-Json
$taskAudit | Add-Member -NotePropertyName tests_passed -NotePropertyValue $true
$taskAudit | Add-Member -NotePropertyName applied -NotePropertyValue $false
if ($Apply) {
    if ((Get-FileHash -LiteralPath $taskJar -Algorithm SHA256).Hash -ne $taskCurrentHash) {
        throw 'Concurrent target JAR change detected; refusing to overwrite'
    }
    Copy-Item -LiteralPath "$taskWork/patched.jar" -Destination $taskJar
    $taskAppliedHash = (Get-FileHash -LiteralPath $taskJar -Algorithm SHA256).Hash
    if ($taskAppliedHash -ne $taskAudit.patched_sha256) { throw 'Applied JAR hash mismatch' }
    $taskAudit.applied = $true
}
$taskAudit | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath "$taskDir/verification.json" -Encoding utf8
