[CmdletBinding()]
param([string[]]$Abis=@('arm64-v8a','x86_64'))
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
Push-Location $PSScriptRoot
try {
    $llvm = Join-Path $env:ANDROID_NDK_HOME 'toolchains\llvm\prebuilt\windows-x86_64\bin'
    $src = 'app\src\main\cpp'
    foreach ($abi in $Abis) {
        $target = switch ($abi) {
            'x86_64' { 'x86_64-linux-android29' }
            'arm64-v8a' { 'aarch64-linux-android29' }
            default { throw "Unsupported ABI $abi" }
        }
        $out = (New-Item -ItemType Directory -Path "build\native\$abi" -Force).FullName
        $lib = Join-Path $env:NCNN_ROOT $abi
        $flags = @("--target=$target",'-O3','-DNDEBUG','-fPIC','-ffunction-sections','-fdata-sections','-fvisibility=hidden')
        foreach($unit in 'kiss_fft','kiss_fftr'){
            & "$llvm\clang.exe" @flags -c "$src\kissfft\$unit.c" -o "$out\$unit.o"
            if ($LASTEXITCODE -ne 0) {throw "Cannot build $unit"}
        }
        $link = @('-std=c++17',"-I$lib\include\ncnn",'-fopenmp','-static-openmp','-static-libstdc++',
            '-shared','-Wl,--gc-sections','-Wl,--exclude-libs,ALL','-Wl,-z,max-page-size=16384',
            '-Wl,--no-undefined','-Wl,-soname,libuvr.so','-s',"$src\engine.cpp","$src\mp3.cpp","$out\kiss_fft.o","$out\kiss_fftr.o",
            "$lib\lib\libncnn.a",'-landroid','-ljnigraphics','-llog','-lm','-o',"$out\libuvr.so")
        & "$llvm\clang++.exe" @flags @link
        if ($LASTEXITCODE -ne 0) {throw "Cannot build $abi"}
        Write-Output "Built $abi"
    }
} finally { Pop-Location }
