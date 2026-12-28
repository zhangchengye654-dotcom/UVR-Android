# Run under PowerShell in the same environment as build.ps1.
$ErrorActionPreference='Stop'
$folder=Join-Path (Split-Path $PSScriptRoot) 'build\deps'
New-Item -ItemType Directory -Path $folder -Force | Out-Null
$archive=Join-Path $folder 'ncnn-20261020-android-vulkan.zip'
$hash='6e0c5f9b397faf32b923de2ef6210af9bf375851869dceff06a8005331981086'
if (!(Test-Path -LiteralPath $archive)) {
    Invoke-WebRequest -Uri 'https://github.com/Tencent/ncnn/releases/download/20261020/ncnn-20261020-android-vulkan.zip' -OutFile $archive
}
if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $hash) { throw 'ncnn checksum mismatch' }
Expand-Archive -LiteralPath $archive -DestinationPath $folder -Force
$env:NCNN_ROOT=Join-Path $folder 'ncnn-20261020-android-vulkan'
Write-Output "NCNN_ROOT=$env:NCNN_ROOT"
