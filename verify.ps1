param([string]$Jar = 'build\libs\omnilogistics-1.0.0.jar')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Drawing
$z = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Jar).Path)
try {
 $entries = @($z.Entries | Where-Object { $_.Name })
 $classes = @($entries | Where-Object FullName -like '*.class')
 $other = @($entries | Where-Object { $_.FullName -notmatch '^(dev/jiuqian/omni/[\w$/]+\.class|assets/omnilogistics/[\w/]+\.(png|json|lang)|mcmod\.info|pack\.mcmeta|META-INF/MANIFEST\.MF)$' })
 if ($other.Count -gt 0) { throw "Unexpected archive entries: $($other.FullName)" }
 foreach ($q in $classes) {
  if ($q.Name -match '(Test|Probe)') {throw "Test in production jar: $($q.Name)"}
 }
 foreach ($required in 'Omni','NodeClient','NodeInspection','Upgrade','NodeButton','NodeTemplate','NodeSignal','SocketMesh','ItemPort','Relay','Clip','ClipItem','ClipRender','ClipFrames','BulkPort','Dispatch','Edit','Policy','FilterPolicy','HeiGhostPlugin','Matrix','MatrixPanel','MatrixEdit','NetworkBook','RouteFilter','SelectedNbt','ChannelFilters','FilterConditions','FilterInventory','WrenchItem','ConsoleControl','ConsoleDashboard','RecipeSpec','RecipeTransfer','FreightStats','FreightScheduler','NetworkBlacklist','EnergyPort','NativeFreight','WrenchArray','integration/ae2s/AeCatalogue','integration/ae2s/AeNetwork','integration/ae2s/AeBridge','integration/ports/ResourcePort') {
  if (!$z.GetEntry("dev/jiuqian/omni/$required.class")) {throw "Missing class $required"}
 }
 $root = (Resolve-Path 'src/main/resources').Path
 $resources = @(Get-ChildItem $root -Recurse -File)
 $images = 0
 $keys = @{}
 foreach ($source in $resources) {
  $relative = $source.FullName.Substring($root.Length + 1).Replace('\','/')
  $entry = $z.GetEntry($relative)
  if (!$entry) {throw "Missing $relative"}
  $stream = $entry.Open()
  try {
   if ((Get-FileHash -InputStream $stream).Hash -ne (Get-FileHash $source.FullName).Hash) {throw "Changed $relative"}
  } finally { $stream.Dispose() }
  if ($source.Extension -eq '.png') {
   $png = [Drawing.Bitmap]::new($source.FullName)
   try {
    $size = if ($relative.Contains('/gui/')) {256} elseif ($relative.EndsWith('/entity/clip_frame.png')) {64} else {16}
    if ($png.Width -ne $size -or $png.Height -ne $size) {throw "Bad dimensions $relative"}
    $images++
   } finally { $png.Dispose() }
  } elseif ($source.Extension -eq '.lang') {
   $keys[$source.BaseName] = @(Get-Content -Encoding utf8 $source.FullName | Where-Object { $_ -and $_ -match '=' -and $_ -notmatch '^\s*#' } | ForEach-Object { ($_ -split '=',2)[0] } | Sort-Object)
  } else {
   $obj = Get-Content -Encoding utf8 $source.FullName -Raw | ConvertFrom-Json
   if ($obj.textures) {
    foreach ($val in $obj.textures.psobject.Properties.Value) {
     if ($val.StartsWith('#')) { $val = $obj.textures.($val.Substring(1)) }
     $id = $val.Replace('omnilogistics:', '')
     if (!$z.GetEntry("assets/omnilogistics/textures/$id.png")) {throw "Unbound texture $id"}
    }
   }
   if ($relative.Contains('/recipes/') -and $obj.result.item -ne "omnilogistics:$($source.BaseName)") {throw "Unexpected recipe output"}
  }
 }
 if ($images -ne 8 -or $entries.Count -ne $resources.Count + $classes.Count + 1) {throw 'Unexpected asset count'}
 if (Compare-Object $keys.en_us $keys.zh_cn) {throw 'Language key mismatch'}
 foreach ($lang in $keys.Values) { if ( ($lang | Group-Object | Where-Object Count -gt 1) ) {throw 'Duplicate language key'} }
 Write-Host "Verified: $($classes.Count) Omni classes, $($resources.Count) unchanged resources, $images PNGs, $($keys.en_us.Count) keys per language; no dependency classes or nested JARs."
} finally { $z.Dispose() }
