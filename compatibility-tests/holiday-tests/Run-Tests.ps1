param([Parameter(Mandatory = $true)][string]$PluginJar)
$ErrorActionPreference = 'Stop'
$taskProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$taskJar = (Resolve-Path $PluginJar).Path
$taskTemp = Join-Path ([System.IO.Path]::GetTempPath()) ('headdrop-holiday-tests-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $taskTemp | Out-Null
$taskSources = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' | ForEach-Object FullName)
$taskSources += Join-Path $taskProjectRoot 'src/main/java/me/rrs/headdrop/util/HolidayManager.java'
& javac --release 21 -cp $taskJar -d (Join-Path $taskTemp 'classes') $taskSources
if ($LASTEXITCODE -ne 0) { throw 'Holiday test compilation failed' }
& java -cp "$(Join-Path $taskTemp 'classes')$([IO.Path]::PathSeparator)$taskJar" me.rrs.headdrop.util.HolidayManagerTest (Join-Path $taskTemp 'data')
if ($LASTEXITCODE -ne 0) { throw 'Holiday tests failed' }
