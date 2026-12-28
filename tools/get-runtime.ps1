$ErrorActionPreference='Stop'
$dir=Join-Path (Split-Path $PSScriptRoot) 'build\et'
New-Item -ItemType Directory -Force $dir | Out-Null
function Get-VerifiedFile([string]$path,[string]$hash,[string]$target) {
    $url=if ($path.StartsWith('https:')) { $path } else { "https://repo.maven.apache.org/maven2/$path" }
    $file=Join-Path $dir (Split-Path $path -Leaf)
    if (!(Test-Path -LiteralPath $file)) {
        & curl.exe -fLsS --retry 3 --max-time 300 $url -o "$file.part"
        if ($LASTEXITCODE) { throw "Failed to fetch $url" }
        Move-Item -LiteralPath "$file.part" -Destination $file -Force
    }
    if ((Get-FileHash -LiteralPath $file).Hash -ne $hash) { throw "Unexpected SHA-256 $file" }
    if ($target) {
        $folder=New-Item -ItemType Directory -Force (Join-Path $dir $target)
        & tar.exe -xf $file -C $folder.FullName
        if ($LASTEXITCODE) { throw "Cannot unpack $file" }
    }
}
Get-VerifiedFile 'org/pytorch/executorch-android/1.5.1/executorch-android-1.5.1.aar' 'D67D39EB51E00C996162E1D9898519A622918B20E4E18EA479F5FEE4FE920E72' 'executorch'
Get-VerifiedFile 'com/facebook/fbjni/fbjni/0.7.0/fbjni-0.7.0.aar' '7E319AE110AC5E5EF18904170AEA5C3E753E915D196699D7FD39D36C8E1DFE36' 'fbjni'
Get-VerifiedFile 'com/facebook/soloader/nativeloader/0.10.5/nativeloader-0.10.5.jar' '971DED86009C0AC56FB2275E128F852E7DCBC41A40CD799688F8A1AEBDE5195D' ''
Get-VerifiedFile 'org/jetbrains/kotlin/kotlin-stdlib/1.9.23/kotlin-stdlib-1.9.23.jar' '8910CC238807D86EF550CB1F0B10DD5ED40B35A4EC1A52525F760AEDE84EAD37' ''
# Only the notices from this archive are packaged. The CPU binaries come from Maven Central.
Get-VerifiedFile 'https://github.com/cwuom/NeriPlayer/releases/download/vocal-separation-v4/nvs-runtime-executorch-1.5.1-arm64-v8a-baseline.zip' 'ba6a55e98bac9223fd86d709a08ffd4095ae6c509cf0a3ecc3f28e812b298916' 'notices'
