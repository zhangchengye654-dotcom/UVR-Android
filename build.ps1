[CmdletBinding()]
param(
    [ValidateSet('universal','arm64-v8a','x86_64')][string]$Abi='universal',
    [switch]$SkipNative,
    [string]$KeyStore,
    [string]$Alias='uvr'
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
function Invoke-AndroidCompiler([string]$tool, [string[]]$arguments) {
    & $tool @arguments
    if ($LASTEXITCODE -ne 0) {throw "Build failed with $tool ($LASTEXITCODE)"}
}
Push-Location $PSScriptRoot
try {
    $abis = @('arm64-v8a','x86_64')
    if ($Abi -ne 'universal') { $abis=@($Abi) }
    if (!$SkipNative) { & .\native.ps1 -Abis $abis }
    $bt=Join-Path $env:ANDROID_HOME 'build-tools\36.0.0'
    $android=Join-Path $env:ANDROID_HOME 'platforms\android-36\android.jar'
    $jdk=Join-Path $env:JAVA_HOME 'bin'
    $main='app\src\main'
    $out=(New-Item -ItemType Directory -Force 'build').FullName
    $tmp=(New-Item -ItemType Directory -Force (Join-Path $out "stage-$Abi")).FullName
    $classes=(New-Item -ItemType Directory -Force "$tmp\classes").FullName
    $generated=(New-Item -ItemType Directory -Force "$tmp\generated").FullName
    $dex=(New-Item -ItemType Directory -Force "$tmp\dex").FullName
    Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class' | Remove-Item -Force
    $xml=Get-Content "$main\AndroidManifest.xml" -Raw -Encoding UTF8
    [IO.File]::WriteAllText("$tmp\AndroidManifest.xml",$xml.Replace('<manifest ','<manifest package="app.uvr.mobile" '))
    Invoke-AndroidCompiler "$bt\aapt2.exe" @('compile','--dir',"$main\res",'-o',"$tmp\resources.zip")
    Invoke-AndroidCompiler "$bt\aapt2.exe" @('link','--manifest',"$tmp\AndroidManifest.xml",'-I',$android,
        '--min-sdk-version','29','--target-sdk-version','36','--version-code','1','--version-name','1.0.0',
        '--java',$generated,'-A',"$main\assets",'-0','bin','-o',"$tmp\packed.apk","$tmp\resources.zip")
    $files=Get-ChildItem -Path "$main\java",$generated -Recurse -Filter '*.java' | ForEach-Object FullName
    Invoke-AndroidCompiler "$jdk\javac.exe" (@('-encoding','UTF-8','-source','8','-target','8','-Xlint:-options',
        '-bootclasspath',"$android;$bt\core-lambda-stubs.jar",'-d',$classes) + $files)
    Invoke-AndroidCompiler "$jdk\jar.exe" @('cf',"$tmp\app.jar",'-C',$classes,'.')
    Invoke-AndroidCompiler "$jdk\java.exe" @('-cp',"$bt\lib\d8.jar",'com.android.tools.r8.D8',
        '--release','--min-api','29','--lib',$android,'--output',$dex,"$tmp\app.jar")
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip=[IO.Compression.ZipFile]::Open("$tmp\packed.apk",[IO.Compression.ZipArchiveMode]::Update)
    try {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$dex\classes.dex",'classes.dex') | Out-Null
        foreach ($arch in $abis) {
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$out\native\$arch\libuvr.so","lib/$arch/libuvr.so") | Out-Null
        }
    } finally { $zip.Dispose() }
    Invoke-AndroidCompiler "$bt\zipalign.exe" @('-P','16','-f','4',"$tmp\packed.apk","$tmp\aligned.apk")
    $apk="$out\UVR-Android-1.0.0-$Abi.apk"
    if (!$KeyStore) {
        $KeyStore="$out\debug.keystore"
        $Alias='androiddebugkey'
        $pass='pass:android'
        $apk="$out\debug-$Abi.apk"
        if (!(Test-Path -LiteralPath $KeyStore)) {
            Invoke-AndroidCompiler "$jdk\keytool.exe" @('-genkeypair','-keystore',$KeyStore,'-storepass','android',
                '-alias',$Alias,'-keyalg','RSA','-keysize','2048','-validity','3650','-dname','CN=Android Debug')
        }
    } else {
        if (!$env:UVR_STORE_PASS) {throw 'Set UVR_STORE_PASS for release signing'}
        $pass='env:UVR_STORE_PASS'
    }
    Invoke-AndroidCompiler "$jdk\java.exe" @('-jar',"$bt\lib\apksigner.jar",'sign','--ks',$KeyStore,
        '--ks-key-alias',$Alias,'--ks-pass',$pass,'--v4-signing-enabled','false','--out',$apk,"$tmp\aligned.apk")
    Invoke-AndroidCompiler "$jdk\java.exe" @('-jar',"$bt\lib\apksigner.jar",'verify','--verbose',$apk)
    Invoke-AndroidCompiler "$bt\zipalign.exe" @('-c','-P','16','4',$apk)
    $hash=(Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
    [IO.File]::WriteAllText("$apk.sha256","$hash  $([IO.Path]::GetFileName($apk))"+[Environment]::NewLine)
    Write-Output $apk
} finally { Pop-Location }
