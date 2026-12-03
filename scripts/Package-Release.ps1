param(
    [Parameter(Mandatory)]
    [ValidatePattern('^\d+\.\d+\.\d+(?:-[A-Za-z0-9.-]+)?$')]
    [string]$Version,

    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem

$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root "build/libs/NormalDiscGolf-$Version-all.jar"
$releaseRoot = Join-Path $root 'build/releases'
$output = Join-Path $releaseRoot $Version
$bundle = Join-Path $releaseRoot "NormalDiscGolf-$Version.zip"
$packDirectory = Join-Path $root "build/release-packs/$Version"
$packNames = @(
    'NormalDiscGolfPack-1.19.4.zip',
    'NormalDiscGolfPack-1.21.8.zip',
    'NormalDiscGolfPack-26.3.zip',
    'NormalDiscGolfPack-26.3-native.zip'
)

function Read-ArchiveText([string]$Path, [string]$EntryName, [string[]]$RequiredEntries = @()) {
    $archive = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Path).Path)
    try {
        $entry = $archive.GetEntry($EntryName)
        if ($null -eq $entry) { throw "Missing $EntryName in $Path" }
        foreach ($required in $RequiredEntries) {
            if ($null -eq $archive.GetEntry($required)) { throw "Missing $required in $Path" }
        }
        $reader = New-Object IO.StreamReader($entry.Open())
        try { $reader.ReadToEnd() } finally { $reader.Dispose() }
    } finally {
        $archive.Dispose()
    }
}

if ((Test-Path -LiteralPath $output) -or (Test-Path -LiteralPath $bundle)) {
    throw "Release $Version already exists in $releaseRoot."
}

$gradleArgs = @("-Pversion=$Version", 'exportReleasePacks')
if ($Offline) { $gradleArgs += '--offline' }
Push-Location -LiteralPath $root
try {
    & (Join-Path $root 'gradlew.bat') @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw "Could not build the candidate JAR and export its resource packs." }
} finally { Pop-Location }

$descriptor = Read-ArchiveText $jar 'plugin.yml'
$versionPattern = '(?m)^version:[ \t]*' + [regex]::Escape($Version) + '[ \t]*\r?$'
if ($descriptor -notmatch $versionPattern) { throw "The JAR descriptor does not declare version $Version." }
foreach ($name in $packNames) {
    $path = Join-Path $PackDirectory $name
    $native = $name -like '*-native.zip'
    $required = if ($native) {
        @('assets/minecraft/shaders/core/item.vsh',
            'assets/ndg/items/flight/starter-putter.json',
            'assets/ndg/textures/gui/panel/rounds.png') | ForEach-Object { "ndg_shaders_26_3/$_" }
    } else { @() }
    $metadata = Read-ArchiveText $path 'pack.mcmeta' $required | ConvertFrom-Json
    $expectedFormat = if ($name -like '*1.19.4*') { 13 } else { 64 }
    if ($metadata.pack.pack_format -ne $expectedFormat) { throw "Unexpected pack format in $name." }
    $shaderOverlay = @($metadata.overlays.entries | Where-Object { $_.directory -eq 'ndg_shaders_26_3' })
    if ($native -ne ($shaderOverlay.Count -gt 0)) {
        throw "Unexpected native shader overlay in $name."
    }
}

New-Item -ItemType Directory -Path $output | Out-Null
Copy-Item -LiteralPath $jar -Destination (Join-Path $output "NormalDiscGolf-$Version.jar")
foreach ($name in $packNames) {
    Copy-Item -LiteralPath (Join-Path $PackDirectory $name) -Destination $output
}
Copy-Item -LiteralPath @((Join-Path $root 'LICENSE'), (Join-Path $root 'RELEASING.md')) -Destination $output

$files = Get-ChildItem -LiteralPath $output -File | Sort-Object Name
$checksums = foreach ($file in $files) {
    $hash = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $($file.Name)"
}
Set-Content -LiteralPath (Join-Path $output 'SHA256SUMS.txt') -Value $checksums -Encoding ASCII
[IO.Compression.ZipFile]::CreateFromDirectory($output, $bundle)
Write-Output $bundle
