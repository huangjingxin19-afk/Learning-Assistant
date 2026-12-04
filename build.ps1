param([string]$Sdk = $env:ANDROID_SDK_ROOT)
$ErrorActionPreference = 'Stop'

function Run([string]$Program, [string[]]$CommandArgs) {
    & $Program @CommandArgs
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

if (!$Sdk) { $Sdk = $env:ANDROID_HOME }
if (!$Sdk) { throw 'Pass -Sdk or set ANDROID_SDK_ROOT or ANDROID_HOME.' }
$Sdk = (Resolve-Path -LiteralPath $Sdk).Path
$tools = Join-Path $Sdk 'build-tools\35.0.0'
$androidJar = Join-Path $Sdk 'platforms\android-35\android.jar'
$build = Join-Path $PSScriptRoot 'build'
$gen = Join-Path $build 'gen'
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
New-Item -ItemType Directory -Force $gen, $classes, $dex | Out-Null
$compiled = Join-Path $build 'resources.zip'
$unsigned = Join-Path $build 'unsigned.apk'
$aligned = Join-Path $build 'study-reminder-unsigned.apk'

Run "$tools\aapt2.exe" @('compile','--dir',"$PSScriptRoot\res",'-o',$compiled)
Run "$tools\aapt2.exe" @('link','--manifest',"$PSScriptRoot\AndroidManifest.xml",
    '-I',$androidJar,'--java',$gen,'-o',$unsigned,$compiled)
$javaFiles = @(Get-ChildItem "$PSScriptRoot\src", $gen -Recurse -Filter '*.java' | ForEach-Object FullName)
Run 'javac.exe' (@('-encoding','UTF-8','--release','8','-classpath',$androidJar,'-d',$classes) + $javaFiles)
$bytecode = Join-Path $build 'classes.jar'
Run 'jar.exe' @('--create','--file',$bytecode,'-C',$classes,'.')
Run "$tools\d8.bat" @('--release','--min-api','26','--lib',$androidJar,'--output',$dex,$bytecode)
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::Open($unsigned, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, "$dex\classes.dex", 'classes.dex') | Out-Null
} finally {
    $archive.Dispose()
}
Run "$tools\zipalign.exe" @('-f','4',$unsigned,$aligned)
Write-Output $aligned
