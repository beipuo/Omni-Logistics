param(
 [string]$GradleHome = "$HOME\.gradle",
 [string]$AeJar = 'D:\MinecraftInstanceAxo\profiles\NovaEngineering-World\mods\AppliedEnergistics2-Supergiant-1.2.0.jar',
 [string]$HeiJar = 'D:\MinecraftInstanceAxo\profiles\NovaEngineering-World\mods\HadEnoughItems_1.12.2-4.38.1.jar',
 [string]$MekJar = 'D:\MinecraftInstanceAxo\profiles\NovaEngineering-World\mods\Mekanism-CE-Unofficial-All-10.0.5.222.jar',
 [string]$CleanroomDev = '',
 [string]$Mappings = '',
 [switch]$RunBaselineTests
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$cache = "$GradleHome\caches"
if (!$CleanroomDev) {
 $CleanroomDev = "$cache\neoformruntime\intermediate_results\recompile_10077d7a283de838bcaf64d5a7ed1ce88732b06b_output.jar"
}
if (!$Mappings) { $Mappings = "$cache\minecraft\de\oceanlabs\mcp\mcp_stable\39\rfg_srgs\mcp-srg.srg" }
function artifact([string]$group,[string]$id,[string]$version,[string]$classifier='') {
 $path = "$cache\modules-2\files-2.1\$group\$id\$version"
 $name = "$id-$version$classifier.jar"
 $match = @(Get-ChildItem -Path "$path\*\$name" -File)
 if($match.Count -ne 1) {throw "Expected exactly one cached $name"}
 return $match[0].FullName
}
function runChecked([string]$exe,[string[]]$arguments) {
 & $exe @arguments
 if($LASTEXITCODE) {throw "$exe failed: $LASTEXITCODE"}
}
foreach($path in $CleanroomDev,$Mappings,$AeJar,$HeiJar,$MekJar) {
 if(!(Test-Path -LiteralPath $path -PathType Leaf)) {throw "Missing $path"}
}
$tools = artifact net.neoforged AutoRenamingTool 2.0.18 -classifier '-all'
function pin($path,$expected) {
 if ((Get-FileHash -LiteralPath $path).Hash -ne $expected) {throw "Unverified build input: $path"}
}
pin $CleanroomDev '8C125695DA3732E16E94EAD22F991FE517C7C0CBB2C1EEF33DFDB6124F081782'
pin $Mappings '3ECD63CDACFDE709D061203C63D4FBE4EB07DF488BABB6E9BBC91CD9F000BFCA'
pin $AeJar '856B163A469F5985ACBBE8B1EB4B4678009D9FAE8ED1F886484EDAD1DD90F0D0'
pin $tools '64ECE9706E5B111CEBCB662D4EAB56BA6B9B9B3B4BEE1766382352FE02A6A7F3'
pin $HeiJar 'F61D5387728ADFB36B07FD8426CE43D9E0F0926C9412F5740B2B0F3DBB587998'
pin $MekJar '932D06D5A8B557D1A7FA787DCA05A6BB952BEB043398BB3EE5117D7E721D91CA'
$cp = @(
 $CleanroomDev
 $AeJar
 $HeiJar
 $MekJar
 artifact com.google.guava guava 33.6.0-jre
 artifact com.google.code.gson gson 2.14.0
 artifact org.apache.commons commons-lang3 3.20.0
 artifact com.google.code.findbugs jsr305 3.0.2
 artifact org.jetbrains annotations 26.0.2-1
 artifact it.unimi.dsi fastutil 8.5.18
 artifact io.netty netty-buffer 4.2.15.Final
 artifact io.netty netty-common 4.2.15.Final
 artifact io.netty netty-transport 4.2.15.Final
 artifact org.apache.logging.log4j log4j-api 2.26.0
 artifact org.apache.logging.log4j log4j-core 2.26.0
 artifact com.mojang authlib 1.5.25
)
$work = "build\local-$([guid]::NewGuid().ToString('N').Substring(0,8))"
$classes = "$work\classes"
$tests = "$work\tests"
$release = 'build\libs\omnilogistics-0.4.0-alpha.jar'
New-Item -Type Directory -Force $classes,$tests,'build\libs' | Out-Null
$src = @(Get-ChildItem src\main\java -Recurse -Filter '*.java' -File | Sort-Object FullName | ForEach-Object FullName)
$opts = @('-proc:none','-encoding','UTF-8','--release','21','-classpath',($cp -join ';'),'-d',$classes)
runChecked javac ($opts + $src)
if($RunBaselineTests) {
 $spec = @(Get-ChildItem src\test\java -Recurse -Filter '*.java' -File | Sort-Object FullName | ForEach-Object FullName)
 if (!$spec.Count) {throw 'No retained baseline test sources'}
 $cfg = Join-Path $pwd "$work\log4j2.xml"
 [IO.File]::WriteAllText($cfg,'<Configuration><Appenders><Console name="Stdout"><PatternLayout pattern="%p %m%n"/></Console></Appenders><Loggers><Root level="warn"><AppenderRef ref="Stdout"/></Root></Loggers></Configuration>')
 $testcp = ($cp + $classes + $tests) -join ';'
 runChecked javac (@('-proc:none','-encoding','UTF-8','--release','21','-classpath',$testcp,'-d',$tests) + $spec)
 foreach($file in $spec) {
  if ($file.EndsWith('Test.java')) {
   $main = ($file -split '\\src\\test\\java\\')[-1].Replace('\','.').Replace('.java','')
   runChecked java @("-Dlog4j2.configurationFile=$cfg","-ea",'-classpath',$testcp,$main)
  }
 }
}
runChecked jar @('--create','--date=2026-01-01T00:00:00Z','--file',"$work\dev.jar",'-C',$classes,'.','-C','src\main\resources','.')
$artArgs = @('-jar',$tools,'--input',"$work\dev.jar",'--output',"$work\production.jar",'--map',$Mappings,'--threads','2')
foreach ($lib in $cp) {$artArgs += @('--lib',$lib)}
runChecked java $artArgs > "$work\remap.log"
# ART writes a decompiler sidecar unrelated to runtime behavior, never ship it.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open((Resolve-Path "$work\production.jar").Path,[IO.Compression.ZipArchiveMode]::Update)
try {
 $sidecar = $zip.GetEntry("fernflower_abstract_parameter_names.txt")
 if ($sidecar) { $sidecar.Delete() }
} finally { $zip.Dispose() }
$check = (javap -classpath "$work\production.jar" dev.jiuqian.omni.Relay | Out-String)
if(!$check.Contains('func_73660_a(') -or !$check.Contains('func_189515_b(')) {throw 'SRG remap failed'}
$runtime = (javap -classpath "$work\production.jar" dev.jiuqian.omni.Clip dev.jiuqian.omni.NetworkBook dev.jiuqian.omni.MatrixPanel | Out-String)
foreach ($method in 'func_70071_h_', 'func_184230_a', 'func_70014_b', 'func_70037_a', 'func_76184_a', 'func_189551_b', 'func_73863_a') {
 if (!$runtime.Contains("$method(")) {throw "Missing production callback $method"}
}
& "$PSScriptRoot\verify.ps1" -Jar "$work\production.jar"
Copy-Item -LiteralPath "$work\production.jar" -Destination $release -Force
Get-FileHash $release | Format-List
