$ErrorActionPreference='Stop'
$dir=Join-Path (Split-Path $PSScriptRoot) 'build'
New-Item -ItemType Directory -Force $dir | Out-Null
$archive=Join-Path $dir 'lame-3.100.tar.gz'
if(!(Test-Path $archive)){
    & curl.exe -fLsS --retry 3 --max-time 120 'https://downloads.sourceforge.net/project/lame/lame/3.100/lame-3.100.tar.gz' -o "$archive.part"
    if($LASTEXITCODE){throw 'Failed to download LAME'}
    Move-Item -LiteralPath "$archive.part" -Destination $archive -Force
}
if((Get-FileHash $archive).Hash -ne 'DDFE36CAB873794038AE2C1210557AD34857A4B6BDC515785D1DA9E175B1DA1E'){throw 'LAME checksum mismatch'}
& tar.exe -xf $archive -C $dir
if($LASTEXITCODE){throw 'Cannot unpack LAME'}
