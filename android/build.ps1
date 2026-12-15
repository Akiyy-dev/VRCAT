# Offline build for Windows PowerShell 5.1 or PowerShell 7.
param(
    [switch]$TestOnly,
    [string]$AndroidPlayer = $env:VRCAT_ANDROID_PLAYER,
    [string]$Jdk = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest

if (-not $AndroidPlayer) {
    $relative = 'Editor\2022.3.22f1\Editor\Data\PlaybackEngines\AndroidPlayer'
    $drive = [IO.Path]::GetPathRoot($PSScriptRoot)
    $locations = @("$env:ProgramFiles\Unity\Hub\$relative", "${drive}vrccunityhub\$relative")
    $AndroidPlayer = $locations | Where-Object { Test-Path -LiteralPath "$_\SDK\platforms\android-32\android.jar" } | Select-Object -First 1
}
if (-not $Jdk) {
    $Jdk = Get-ChildItem -Path "$env:ProgramFiles\Java\jdk-17*" -Directory -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $Jdk -or -not (Test-Path -LiteralPath "$Jdk\bin\keytool.exe")) {
    throw 'Set JAVA_HOME or pass -Jdk with the JDK 17 installation folder.'
}
if (-not $AndroidPlayer -or -not (Test-Path -LiteralPath "$AndroidPlayer\Tools\gradle\lib\kotlin-stdlib-1.5.21.jar")) {
    throw 'Pass -AndroidPlayer with the Unity 2022.3.22f1 AndroidPlayer folder.'
}

function Invoke-BuildTool([string]$Program) {
    & $Program @args
    if ($LASTEXITCODE -ne 0) {
        throw "$Program failed with exit code $LASTEXITCODE."
    }
}

$root = Split-Path -Parent $PSScriptRoot
$work = Join-Path "$PSScriptRoot\build" ([guid]::NewGuid().ToString('N'))
$wav = "$root\templates\diaoyu.wav"
$java = "$Jdk\bin\java.exe"
$lib = "$AndroidPlayer\Tools\gradle\lib"
$stdlib = "$lib\kotlin-stdlib-1.5.21.jar"
$sdk = "$AndroidPlayer\SDK"
$tools = "$sdk\build-tools\32.0.0"
$platform = "$sdk\platforms\android-32\android.jar"
$compiler = @(
    '-Dfile.encoding=UTF-8', '-cp', "$lib\*", 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
    '-no-stdlib', '-no-reflect', '-jvm-target', '1.8'
)
New-Item -ItemType Directory -Path $work | Out-Null

Write-Host 'Compiling and running JVM tests...'
$testSources = @("$PSScriptRoot\src\BiteDetector.kt", "$PSScriptRoot\src\Osc.kt", "$PSScriptRoot\src\FishingLoop.kt")
$testSources += (Get-ChildItem -LiteralPath "$PSScriptRoot\tests" -Filter '*.kt' -File).FullName
Invoke-BuildTool $java @compiler -classpath $stdlib -d "$work\tests.jar" @testSources
foreach ($test in 'OscTestKt', 'BiteTestKt', 'FishingLoopTestKt', 'AutoIntegrationTestKt') {
    Invoke-BuildTool $java -ea -cp "$work\tests.jar;$stdlib" "dev.akiyy.vrcat.$test" $wav
}
if ($TestOnly) { return }

Write-Host 'Compiling Android code and resources...'
$sources = (Get-ChildItem -LiteralPath "$PSScriptRoot\src" -Filter '*.kt' -File).FullName
Invoke-BuildTool $java @compiler -no-jdk -classpath "$stdlib;$platform" -d "$work\app.jar" @sources

# The SDK 32 d8.bat passes java.ext.dirs, which JDK 17 no longer supports.
New-Item -ItemType Directory -Path "$work\dex", "$work\assets" | Out-Null
Invoke-BuildTool $java -cp "$tools\lib\d8.jar" com.android.tools.r8.D8 --min-api 29 --lib $platform --output "$work\dex" "$work\app.jar" $stdlib
Copy-Item -LiteralPath $wav -Destination "$work\assets\diaoyu.wav"
$aapt = "$tools\aapt2.exe"
Invoke-BuildTool $aapt compile --dir "$PSScriptRoot\res" -o "$work\res.zip"
Invoke-BuildTool $aapt link -I $platform --manifest "$PSScriptRoot\AndroidManifest.xml" -A "$work\assets" -0 wav -o "$work\base.apk" "$work\res.zip"
Invoke-BuildTool "$Jdk\bin\jar.exe" --update --file "$work\base.apk" -C "$work\dex" .
Invoke-BuildTool "$tools\zipalign.exe" 4 "$work\base.apk" "$work\aligned.apk"

# Local debug identity only. Preserve it so subsequent test builds can update in place.
$key = "$PSScriptRoot\.signing\debug.keystore"
if (-not (Test-Path -LiteralPath $key)) {
    New-Item -ItemType Directory -Path "$PSScriptRoot\.signing" -Force | Out-Null
    Invoke-BuildTool "$Jdk\bin\keytool.exe" -genkeypair -keystore $key -storepass android -keypass android -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Android Debug,O=Android,C=US'
}
$name = 'VRCAT-0.2.0.apk'
$apk = "$work\$name"
$signer = "$tools\lib\apksigner.jar"
Invoke-BuildTool $java -jar $signer sign --ks $key --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out $apk "$work\aligned.apk"

Write-Host 'Verifying signature, alignment, manifest and asset...'
Invoke-BuildTool $java -jar $signer verify --verbose --print-certs $apk
Invoke-BuildTool "$tools\zipalign.exe" -c 4 $apk
$badging = Invoke-BuildTool $aapt dump badging $apk
if (-not ($badging -cmatch "^package: name='dev\.akiyy\.vrcat' versionCode='2' versionName='0\.2\.0'") -or
    $badging -cnotcontains "sdkVersion:'29'" -or $badging -cnotcontains "targetSdkVersion:'35'") {
    throw "Unexpected package or SDK versions in $apk."
}
$old = "$root\dist\VRCAT-0.1.0-test.apk"
if (Test-Path -LiteralPath $old) {
    $prior = Invoke-BuildTool $java -jar $signer verify --print-certs $old
    $current = Invoke-BuildTool $java -jar $signer verify --print-certs $apk
    $digest = '^Signer #1 certificate SHA-256 digest: '
    if (-not ($prior -match $digest) -or [string]($prior -match $digest) -ne [string]($current -match $digest)) {
        throw 'Signing identity changed. Preserve the original local test key for in-place updates.'
    }
    Write-Host 'Signing certificate matches VRCAT 0.1.0-test.'
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $assets = @($zip.Entries | Where-Object { $_.FullName -like 'assets/*' })
    if (-not $zip.GetEntry('classes.dex') -or $assets.Count -ne 1 -or
        $assets[0].FullName -cne 'assets/diaoyu.wav') {
        throw 'Missing classes.dex or unexpected APK assets.'
    }
    $stream = $assets[0].Open()
    try { $assetHash = (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash }
    finally { $stream.Dispose() }
    if ($assetHash -ne (Get-FileHash -LiteralPath $wav -Algorithm SHA256).Hash) {
        throw 'Packaged diaoyu.wav does not match the source template.'
    }
} finally { $zip.Dispose() }

$hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$output = "$root\dist\$name"
New-Item -ItemType Directory -Path "$root\dist" -Force | Out-Null
Copy-Item -LiteralPath $apk -Destination $output -Force
if ((Get-FileHash -LiteralPath $output -Algorithm SHA256).Hash -ne $hash) {
    throw 'Final APK checksum mismatch.'
}
Set-Content -LiteralPath "$output.sha256" -Value "$hash  $name" -Encoding Ascii
Write-Host "Built $output"
Write-Host "SHA256 $hash"
