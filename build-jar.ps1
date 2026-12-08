$ErrorActionPreference = 'Stop'
$root = $env:STARSECTOR_ROOT
if (!$root) { $root = Join-Path $PSScriptRoot '../..' }
$core = Join-Path $root 'starsector-core'
if (!(Test-Path -LiteralPath $core -PathType Container)) { $core = $root }
$mods = $env:MODS_ROOT
if (!$mods) { $mods = Join-Path $root 'mods' }

$javac = (Get-Command javac -CommandType Application | Select-Object -First 1).Source
$jar = Join-Path (Split-Path $javac) ('jar' + [IO.Path]::GetExtension($javac))
$version = & $javac -version
if ($LASTEXITCODE -ne 0 -or $version -notmatch '^javac 17(\.|$)') { throw "JDK 17 required, found $version" }

$classPath = foreach ($name in 'starfarer.api','starfarer_obf','fs.common_obf','lwjgl','lwjgl_util','log4j-1.2.9','json','xstream-1.4.10') {
    (Get-Item -LiteralPath (Join-Path $core "$name.jar")).FullName
}
$cached = if ($env:DEPS_DIR) { Get-ChildItem -LiteralPath $env:DEPS_DIR -File -Filter '*.jar' }
$installed = if (Test-Path -LiteralPath $mods -PathType Container) { Get-ChildItem -LiteralPath $mods -Directory }
foreach ($name in 'LazyLib','ashlib','bmo','Vok','AodCapitals','ExerelinCore','HMI') {
    $matchesForJar = @($cached | Where-Object { $_ -and ($_.Name -eq "$name.jar" -or $_.Name -like "*-$name.jar") })
    if (!$matchesForJar.Count) {
        $matchesForJar = @(foreach ($mod in $installed) {
            $path = Join-Path $mod.FullName "jars/$name.jar"
            if (Test-Path -LiteralPath $path -PathType Leaf) { Get-Item -LiteralPath $path }
        })
    }
    if ($matchesForJar.Count -ne 1) { throw "Expected one $name.jar in DEPS_DIR or installed mods, found $($matchesForJar.Count)." }
    $classPath += $matchesForJar[0].FullName
}

$build = Join-Path $PSScriptRoot ('.build/' + [guid]::NewGuid())
$classes = Join-Path $build 'classes'
[IO.Directory]::CreateDirectory($classes) | Out-Null
try {
    [string[]]$sources = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Recurse -File -Filter '*.java' |
        ForEach-Object { '"' + $_.FullName.Replace('\','/') + '"' }
    [Array]::Sort($sources, [StringComparer]::Ordinal)
    $sourceList = Join-Path $build 'sources.args'
    [IO.File]::WriteAllLines($sourceList, $sources, [Text.UTF8Encoding]::new($false))
    & $javac '-J-Dfile.encoding=UTF-8' -encoding UTF-8 --release 17 -proc:none -sourcepath $classes -classpath ($classPath -join [IO.Path]::PathSeparator) -d $classes "@$sourceList"
    if ($LASTEXITCODE -ne 0) { throw 'Java compilation failed.' }

    $pending = Join-Path $build 'AoTDToolboxTheory.jar'
    & $jar --create --file $pending --no-manifest --date=2000-01-01T00:00:00Z -C $classes .
    if ($LASTEXITCODE -ne 0) { throw 'JAR creation failed.' }
    Move-Item -LiteralPath $pending -Destination (Join-Path $PSScriptRoot 'jars/AoTDToolboxTheory.jar') -Force
    Write-Host "Compiled $($sources.Count) sources with $version into jars/AoTDToolboxTheory.jar"
} finally {
    $buildParent = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '.build')).ProviderPath
    if ((Split-Path (Resolve-Path -LiteralPath $build).ProviderPath) -eq $buildParent) {
        Remove-Item -LiteralPath $build -Recurse -Force
    }
}
