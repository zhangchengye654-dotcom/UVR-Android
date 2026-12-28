# Fetch only at build time. The installed application has no model download feature.
$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot '..\build\offline'
New-Item -ItemType Directory -Force $dir | Out-Null
$source='https://github.com/cwuom/NeriPlayer/releases/download/vocal-separation-v4/'
$assets=[ordered]@{
    'nvs-m-v1.pte'='ec4d847ff9dd4ec3f5d56d9dcb8f80bfca0de9ff04e52a5d8a39749a9a28e756'
    'nvs-p-v5.pte'='a2237ef7d292945c6da89a76433feba6029e7d1e0f925a2eeb1472e68ae4dfa2'
    'nvs-p-v5-f16.gguf'='e2894285c4dac46c714327d459d4bbaa4bd295bf8c517c4e1ec019ffc67d1091'
    'nvs-p-v5-training-data.csv'='c47bbfc4212fce55678ade534cffc656fb7bc30bfff7b86527017cdb485acaef'
    'kara.bin'='7747b1e51a8ea58b4f95e0cdd49795266859d88b5fdc1188d6fd1a0e2a0ede8b'
    'hq5.bin'='0b74f43fc15f27f5b90c33cf46306c6af399603636ebf4fa861f7658de2a3448'
    'vocft.bin'='f289ae6d85b7026e7e77d28946ce2dda4e0b96de019effdac857389fa2a91ed9'
    'reverb.bin'='c6827553538d1b4726d66337c6371424a92977167df3b359bfb5891508f95832'
}
foreach ($file in $assets.Keys) {
    $path=Join-Path $dir $file
    if (!(Test-Path -LiteralPath $path)) {
        if ($file.EndsWith('.bin')) {throw "Generate $file first with python tools/export.py"}
        & curl.exe -fLsS --retry 4 -C - "$source$file" -o "$path.part"
        if ($LASTEXITCODE) {throw "Cannot fetch $file"}
        if ((Get-FileHash "$path.part").Hash -ne $assets[$file]) {throw "Unexpected hash for $file"}
        Move-Item -LiteralPath "$path.part" -Destination $path
    }
    if ((Get-FileHash $path).Hash -ne $assets[$file]) {throw "Unexpected hash for $file"}
    $path
}
