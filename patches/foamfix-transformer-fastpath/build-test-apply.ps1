param([switch]$Apply)
$ErrorActionPreference = 'Stop'
$root = Join-Path $PSScriptRoot '../..'
Set-Location $root
$j = Join-Path $env:APPDATA 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
$build = 'patches/foamfix-transformer-fastpath/build'
New-Item -ItemType Directory -Force "$build/runtime","$build/tools","$build/test-classes" | Out-Null
$jar = 'instance/game/mods/foamfix-0.10.14-1.12.2.jar'
if (!(Test-Path "$build/original.jar")) { Copy-Item -LiteralPath $jar -Destination "$build/original.jar" }
else {
    $currentHash = (Get-FileHash -LiteralPath $jar).Hash
    $originalHash = (Get-FileHash -LiteralPath "$build/original.jar").Hash
    $previousHash = if (Test-Path "$build/patched.jar") { (Get-FileHash -LiteralPath "$build/patched.jar").Hash } else { '' }
    if ($currentHash -ne $originalHash -and $currentHash -ne $previousHash) {
        throw 'Target changed since the saved baseline; use a fresh build directory to preserve newer patches.'
    }
}
$asm = Get-ChildItem instance/libraries/org/ow2/asm -Recurse -Filter '*.jar' | Where-Object { $_.FullName -notmatch 'deprecated' }
$guava = 'instance/libraries/com/google/guava/guava/21.0/guava-21.0.jar'
$cp = (($asm.FullName + (Join-Path (Get-Location) $guava)) -join ';')
function Run-JavaTool($tool, $arguments, $log) {
    $p = Start-Process -FilePath "$j/$tool.exe" -ArgumentList $arguments -Wait -NoNewWindow -PassThru -RedirectStandardOutput "$build/$log.out" -RedirectStandardError "$build/$log.err"
    Get-Content "$build/$log.out"
    if ($p.ExitCode -ne 0) { Get-Content "$build/$log.err"; throw "$tool failed: $($p.ExitCode)" }
}
Run-JavaTool 'javac' @('-d',"$build/test-classes",'patches/foamfix-transformer-fastpath/test-stubs/net/minecraft/launchwrapper/IClassTransformer.java','patches/foamfix-transformer-fastpath/test-stubs/net/minecraft/launchwrapper/LaunchClassLoader.java') 'stubs'
Run-JavaTool 'javac' @('--release','8','-cp',"`"$cp;$build/original.jar;$build/test-classes`"",'-d',"$build/runtime",'patches/foamfix-transformer-fastpath/FoamFixFastPath.java') 'runtime'
Run-JavaTool 'javac' @('-cp',"`"$cp`"",'-d',"$build/tools",'patches/JeiFoamPatchIO.java','patches/foamfix-transformer-fastpath/PatchFoamFixFastPath.java','patches/foamfix-transformer-fastpath/TestFoamFixFastPath.java') 'tools'
Run-JavaTool 'java' @('-cp',"`"$cp;$build/tools`"",'PatchFoamFixFastPath',"$build/original.jar","$build/patched.jar","$build/runtime") 'patch'
Run-JavaTool 'java' @('-Xmx2g','-cp',"`"$cp;$build/tools`"",'TestFoamFixFastPath',"$build/original.jar","$build/patched.jar") 'results'
if ($Apply) { Copy-Item -LiteralPath "$build/patched.jar" -Destination $jar }
