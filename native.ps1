[CmdletBinding()]
param([string[]]$Abis=@('arm64-v8a','x86_64'))
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
Push-Location $PSScriptRoot
try {
    $llvm = Join-Path $env:ANDROID_NDK_HOME 'toolchains\llvm\prebuilt\windows-x86_64\bin'
    $src = 'app\src\main\cpp'
    $lame=Join-Path $PSScriptRoot 'build\lame-3.100'
    if(!(Test-Path "$lame\include\lame.h")){ & .\tools\get-lame.ps1 }
    foreach ($abi in $Abis) {
        $target = switch ($abi) {
            'x86_64' { 'x86_64-linux-android29' }
            'arm64-v8a' { 'aarch64-linux-android29' }
            default { throw "Unsupported ABI $abi" }
        }
        $out = (New-Item -ItemType Directory -Path "build\native\$abi" -Force).FullName
        $lib = Join-Path $env:NCNN_ROOT $abi
        $flags = @("--target=$target",'-O3','-DNDEBUG','-fPIC','-ffunction-sections','-fdata-sections','-fvisibility=hidden')
        $mp3=Get-ChildItem "$lame\libmp3lame\*.c" | ForEach-Object FullName
        $opts=@("--target=$target",'-O3','-DNDEBUG','-fPIC','-std=gnu11','-Wno-absolute-value','-Wno-shift-negative-value','-Wno-tautological-pointer-compare','-DSTDC_HEADERS=1','-DHAVE_INTTYPES_H=1',
            '-DHAVE_ERRNO_H=1','-DHAVE_FCNTL_H=1','-DHAVE_UNISTD_H=1','-DHAVE_STRCHR=1','-DHAVE_MEMCPY=1',
            '-DSIZEOF_LONG=8','-DSIZEOF_INT=4','-DSIZEOF_SHORT=2','-DSIZEOF_FLOAT=4','-DSIZEOF_DOUBLE=8',
            '-DIEEE754_FLOAT32_T=float','-Dieee754_float32_t=float','-Dieee754_float64_t=double',
            '-DHAVE_STDINT_H=1','-DHAVE_STRINGS_H=1','-DHAVE_LONG_DOUBLE=1','-DLAME_LIBRARY_BUILD=1',
            "-I$lame\include","-I$lame\libmp3lame",'-shared','-Wl,-z,max-page-size=16384','-Wl,--no-undefined',
            '-Wl,-soname,libmp3lame.so','-s','-lm','-o',"$out\libmp3lame.so")
        & "$llvm\clang.exe" @opts @mp3
        if ($LASTEXITCODE -ne 0) {throw "Cannot build MP3 encoder $abi"}
        foreach($unit in 'kiss_fft','kiss_fftr'){
            & "$llvm\clang.exe" @flags -c "$src\kissfft\$unit.c" -o "$out\$unit.o"
            if ($LASTEXITCODE -ne 0) {throw "Cannot build $unit"}
        }
        $link = @('-std=c++17',"-I$lib\include\ncnn",'-fopenmp','-static-openmp','-static-libstdc++',
            '-shared','-Wl,--gc-sections','-Wl,--exclude-libs,ALL','-Wl,-z,max-page-size=16384',
            '-Wl,--no-undefined','-Wl,-soname,libuvr.so','-s',"$src\engine.cpp","$src\mp3.cpp","$src\mp3encode.cpp","-I$lame\include","$out\libmp3lame.so","$out\kiss_fft.o","$out\kiss_fftr.o",
            "-L$lib\lib",'-Wl,--start-group','-lncnn','-lglslang','-lMachineIndependent','-lGenericCodeGen',
            '-lOSDependent','-lSPIRV','-lglslang-default-resource-limits','-Wl,--end-group','-ldl','-landroid','-ljnigraphics','-llog','-lm','-o',"$out\libuvr.so")
        & "$llvm\clang++.exe" @flags @link
        if ($LASTEXITCODE -ne 0) {throw "Cannot build $abi"}
        if ($abi -eq 'arm64-v8a') { & .\tools\get-hexagon.ps1 }
        Write-Output "Built $abi"
    }
} finally { Pop-Location }
