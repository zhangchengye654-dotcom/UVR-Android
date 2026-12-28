$ErrorActionPreference='Stop'
$build=Join-Path $PSScriptRoot '..\build'
$archive="$build\snapdragon-b13758.tar.gz"
if (!(Test-Path $archive)) {
    & curl.exe -fsSL --retry 4 -o "$archive.part" 'https://github.com/ggml-org/llama.cpp/releases/download/b13758/llama-b13758-bin-android-arm64-snapdragon.tar.gz'
    if ($LASTEXITCODE -ne 0) {throw 'Unable to get ggml'}
    Move-Item -LiteralPath "$archive.part" -Destination $archive
}
if ((Get-FileHash $archive).Hash -ne '46f951220bbadda7c781356aeea7f940aa213df7d56f98b12b46e9e93bc98d01') {throw 'Unexpected ggml archive'}
& tar.exe -xf $archive -C $build llama-b13758/include llama-b13758/lib/libggml-base.so llama-b13758/lib/libggml-hexagon.so 'llama-b13758/lib/libggml-htp-*.so'
if ($LASTEXITCODE -ne 0) {throw 'Unable to extract ggml'}
$ggml="$build\llama-b13758"
$target=(New-Item -ItemType Directory -Force "$build\native\arm64-v8a").FullName
$bin="$env:ANDROID_NDK_HOME\toolchains\llvm\prebuilt\windows-x86_64\bin"
foreach ($lib in 'libggml-base.so','libggml-hexagon.so'){
    & "$bin\llvm-strip.exe" --strip-debug -o "$target\$lib" "$ggml\lib\$lib"
    if ($LASTEXITCODE -ne 0) {throw 'Cannot strip ggml'}
}
$flags=@('--target=aarch64-linux-android31','-O3','-DNDEBUG','-fPIC','-std=c++17','-static-libstdc++',
    '-shared','-Wl,--exclude-libs,ALL','-Wl,-z,max-page-size=16384','-Wl,--no-undefined',
    '-Wl,-soname,libnvsnpu.so','-s',"-I$ggml\include","$PSScriptRoot\..\app\src\main\cpp\npu\nvs_npu.cpp",
    "-L$target",'-lggml-hexagon','-lggml-base','-llog','-lm','-ldl','-o',"$target\libnvsnpu.so")
& "$bin\clang++.exe" @flags
if ($LASTEXITCODE -ne 0) {throw 'Cannot link Hexagon bridge'}
