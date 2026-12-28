# Run under PowerShell in the same environment as build.ps1.
$ErrorActionPreference='Stop'
$folder=Join-Path (Split-Path $PSScriptRoot) 'build\deps'
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$archive=Join-Path $folder 'ncnn-20261020-android.zip'
$hash='62a9edb493ceb42a5c9cbf2d3a79b3f44bff06c625134ffb64d183dcc42c25fc'
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -Uri 'https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android.zip' -OutFile $archive
}
if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $hash) { throw 'ncnn checksum mismatch' }
Expand-Archive -LiteralPath $archive -DestinationPath $folder -Force
$env:NCNN_ROOT=Join-Path $folder 'ncnn-20261020-android'
Write-Output "NCNN_ROOT=$env:NCNN_ROOT"
