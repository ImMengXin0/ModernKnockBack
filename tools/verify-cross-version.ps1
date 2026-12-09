param(
    [Parameter(Mandatory)][string[]]$RuntimeDirectory,
    [Parameter(Mandatory)][string]$PluginJar,
    [string]$JdkHome = $env:JAVA_HOME
)
# Offline check: provide Paperclip runtimes with already patched versions/ and libraries/.
$ErrorActionPreference = 'Stop'
$jar = (Resolve-Path -LiteralPath $PluginJar).Path
$source = Join-Path $PSScriptRoot 'CrossVersionProbe.java'
foreach ($runtimePath in $RuntimeDirectory) {
    $runtime = (Resolve-Path -LiteralPath $runtimePath).Path
    $core = @(Get-ChildItem -LiteralPath (Join-Path $runtime 'versions') -Recurse -Filter '*.jar')
    if ($core.Count -ne 1) { throw "Expected exactly one patched server in $runtime/versions" }
    $libs = @(Get-ChildItem -LiteralPath (Join-Path $runtime 'libraries') -Recurse -Filter '*.jar')
    $classes = Join-Path $runtime 'modernkb-probe-classes'
    [void][IO.Directory]::CreateDirectory($classes)
    $cp = (@($jar, $core[0].FullName) + $libs.FullName) -join [IO.Path]::PathSeparator
    $argsPath = Join-Path $classes 'compiler.args'
    $encoding = [Text.UTF8Encoding]::new($false)
    [IO.File]::WriteAllLines($argsPath, @('-proc:none', '-encoding', 'UTF-8', '-cp', ('"'+$cp.Replace('\','/')+'"'), '-d', ('"'+$classes.Replace('\','/')+'"'), ('"'+$source.Replace('\','/')+'"')), $encoding)
    & (Join-Path $JdkHome 'bin/javac') "@$argsPath"
    if ($LASTEXITCODE -ne 0) { throw "Probe compilation failed: $runtime" }
    $argsPath = Join-Path $classes 'runtime.args'
    [IO.File]::WriteAllLines($argsPath, @('-XX:ActiveProcessorCount=2', '-Xmx384m', '-cp', ('"'+$classes.Replace('\','/')+[IO.Path]::PathSeparator+$cp.Replace('\','/')+'"'), 'cn.mx.modernkb.compat.CrossVersionProbe'), $encoding)
    Push-Location -LiteralPath $classes
    try {
        & (Join-Path $JdkHome 'bin/java') "@$argsPath"
        if ($LASTEXITCODE -ne 0) { throw "Native compatibility probe failed: $runtime" }
    } finally { Pop-Location }
    Write-Output "PASS $($core[0].Name)"
}
