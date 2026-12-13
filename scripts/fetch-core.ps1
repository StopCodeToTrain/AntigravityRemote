$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent $PSScriptRoot
$JniDir = Join-Path $RootDir "app\src\main\jniLibs\arm64-v8a"
$AssetsDir = Join-Path $RootDir "app\src\main\assets\mihomo"

New-Item -ItemType Directory -Force -Path $JniDir | Out-Null
New-Item -ItemType Directory -Force -Path $AssetsDir | Out-Null

$MihomoVersion = "v1.19.34"
$MihomoUrl = "https://github.com/MetaCubeX/mihomo/releases/download/$MihomoVersion/mihomo-android-arm64-v8-$MihomoVersion.gz"
$TempGz = Join-Path ([System.IO.Path]::GetTempPath()) "mihomo-android-arm64-v8-$MihomoVersion.gz"
$LibMihomoPath = Join-Path $JniDir "libmihomo.so"

Write-Host "Downloading mihomo $MihomoVersion (arm64-v8a)..."
Invoke-WebRequest -Uri $MihomoUrl -OutFile $TempGz -UseBasicParsing

Write-Host "Extracting to $LibMihomoPath..."
$inStream = [System.IO.File]::OpenRead($TempGz)
try {
    $gzipStream = New-Object System.IO.Compression.GzipStream($inStream, [System.IO.Compression.CompressionMode]::Decompress)
    try {
        $outStream = [System.IO.File]::Create($LibMihomoPath)
        try {
            $gzipStream.CopyTo($outStream)
        } finally {
            $outStream.Dispose()
        }
    } finally {
        $gzipStream.Dispose()
    }
} finally {
    $inStream.Dispose()
    Remove-Item -Force -ErrorAction SilentlyContinue $TempGz
}

$CountryUrl = "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/country-lite.mmdb"
$GeoIpUrl = "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/geoip-lite.metadb"

Write-Host "Downloading Country.mmdb..."
Invoke-WebRequest -Uri $CountryUrl -OutFile (Join-Path $AssetsDir "Country.mmdb") -UseBasicParsing

Write-Host "Downloading geoip.metadb..."
Invoke-WebRequest -Uri $GeoIpUrl -OutFile (Join-Path $AssetsDir "geoip.metadb") -UseBasicParsing

Write-Host "Done! Core binary and Geo databases are ready."
