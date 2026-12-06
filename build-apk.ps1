[CmdletBinding()]
param(
    [string]$SdkRoot = $env:ANDROID_SDK_ROOT,
    [string]$JdkRoot = $env:JAVA_HOME,
    [string]$SigningDirectory = (Join-Path $PSScriptRoot '.signing')
)

$ErrorActionPreference = 'Stop'
if (-not $SdkRoot) { $SdkRoot = $env:ANDROID_HOME }
if (-not $SdkRoot) { $SdkRoot = Join-Path $PSScriptRoot '.toolchain\sdk' }
$SdkRoot = (Resolve-Path -LiteralPath $SdkRoot).Path
if (-not $JdkRoot) {
    $javaProperties = & java -XshowSettings:properties -version 2>&1
    $homeLine = $javaProperties | Select-String '^\s*java\.home\s*=\s*(.+)$' | Select-Object -First 1
    if ($homeLine) { $JdkRoot = $homeLine.Matches[0].Groups[1].Value.Trim() }
}
if (-not $JdkRoot -or -not (Test-Path (Join-Path $JdkRoot 'bin\javac.exe'))) {
    throw 'Set -JdkRoot to JDK 17 or later.'
}
$toolsDir = Join-Path $SdkRoot 'build-tools\36.0.0'
if (-not (Test-Path -LiteralPath $toolsDir)) {
    $toolsDir = Join-Path $SdkRoot 'build-tools\android-16'
}
$androidJar = Join-Path $SdkRoot 'platforms\android-36\android.jar'
if (-not (Test-Path -LiteralPath $androidJar) -or -not (Test-Path -LiteralPath $toolsDir)) {
    throw 'Install Android SDK Platform 36 and Build-Tools 36.0.0.'
}

function Invoke-BuildStep($program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE -ne 0) { throw "Build tool failed ($LASTEXITCODE): $program" }
}

$buildDir = Join-Path $PSScriptRoot 'build'
$workDir = Join-Path $buildDir ([guid]::NewGuid().ToString('N'))
$generated = Join-Path $workDir 'generated'
$classes = Join-Path $workDir 'classes'
$dex = Join-Path $workDir 'dex'
$signing = $SigningDirectory
$keystore = Join-Path $signing 'workout-local.p12'
$passwordFile = Join-Path $signing 'password.txt'
New-Item -ItemType Directory -Force -Path $generated,$classes,$dex,$signing | Out-Null

if (-not (Test-Path -LiteralPath $keystore)) {
    if (-not (Test-Path -LiteralPath $passwordFile)) {
        $random = [byte[]]::new(24)
        $generator = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $generator.GetBytes($random) } finally { $generator.Dispose() }
        [IO.File]::WriteAllText($passwordFile, [Convert]::ToBase64String($random))
    }
}
if (-not (Test-Path -LiteralPath $passwordFile)) {
    throw 'The existing signing key needs its original password.txt.'
}

$previousJdk = $env:JAVA_HOME
$env:JAVA_HOME = $JdkRoot
$env:WORKOUT_SIGNING_PASSWORD = [IO.File]::ReadAllText($passwordFile).Trim()
Push-Location $PSScriptRoot
try {
    if (-not (Test-Path -LiteralPath $keystore)) {
        Invoke-BuildStep (Join-Path $JdkRoot 'bin\keytool.exe') @(
            '-genkeypair', '-storetype', 'PKCS12', '-keystore', $keystore,
            '-storepass:env', 'WORKOUT_SIGNING_PASSWORD', '-keypass:env', 'WORKOUT_SIGNING_PASSWORD',
            '-alias', 'workout', '-keyalg', 'RSA', '-keysize', '3072',
            '-validity', '10000', '-dname', 'CN=Workout Timer Local'
        )
    }

    $resources = Join-Path $workDir 'resources.zip'
    $unpacked = Join-Path $workDir 'app-unaligned.apk'
    $aligned = Join-Path $workDir 'app-aligned.apk'
    $signed = Join-Path $workDir 'app-signed.apk'
    $manifestFile = Join-Path $workDir 'AndroidManifest.xml'
    $manifest = [xml](Get-Content -LiteralPath 'app/src/main/AndroidManifest.xml' -Raw)
    $version = $manifest.DocumentElement.GetAttribute('versionName', 'http://schemas.android.com/apk/res/android')
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Set a valid versionName in AndroidManifest.xml.' }
    $manifest.DocumentElement.SetAttribute('package', 'app.workouttimer')
    $manifest.Save($manifestFile)
    $aapt = Join-Path $toolsDir 'aapt2.exe'
    Invoke-BuildStep $aapt @('compile', '--dir', 'app/src/main/res', '-o', $resources)
    Invoke-BuildStep $aapt @(
        'link', '-I', $androidJar, '--manifest', $manifestFile,
        '--min-sdk-version', '26', '--target-sdk-version', '36',
        '--custom-package', 'app.workouttimer', '--java', $generated, '-o', $unpacked, $resources
    )
    $javaSources = @(Get-ChildItem -Path 'app/src/main/java',$generated -File -Recurse -Filter '*.java' |
        ForEach-Object FullName)
    Invoke-BuildStep (Join-Path $JdkRoot 'bin\javac.exe') (@(
        '--release','17','-encoding','UTF-8','-classpath',$androidJar,'-d',$classes
    ) + $javaSources)
    $classFiles = @(Get-ChildItem -LiteralPath $classes -File -Recurse -Filter '*.class' |
        ForEach-Object FullName)
    Invoke-BuildStep (Join-Path $JdkRoot 'bin\java.exe') (@(
        '-cp',(Join-Path $toolsDir 'lib\d8.jar'),'com.android.tools.r8.D8',
        '--release','--lib',$androidJar,'--min-api','26','--output',$dex
    ) + $classFiles)
    Invoke-BuildStep (Join-Path $JdkRoot 'bin\jar.exe') @(
        '--update','--file',$unpacked,'--no-manifest','-C',$dex,'classes.dex'
    )
    Invoke-BuildStep (Join-Path $toolsDir 'zipalign.exe') @('-f','4',$unpacked,$aligned)
    $signer = Join-Path $toolsDir 'lib\apksigner.jar'
    Invoke-BuildStep (Join-Path $JdkRoot 'bin\java.exe') @(
        '-jar',$signer,'sign','--ks',$keystore,'--ks-key-alias','workout',
        '--ks-pass','env:WORKOUT_SIGNING_PASSWORD','--out',$signed,$aligned
    )
    Invoke-BuildStep (Join-Path $JdkRoot 'bin\java.exe') @(
        '-jar',$signer,'verify','--verbose',$signed
    )
    Invoke-BuildStep (Join-Path $toolsDir 'zipalign.exe') @('-c','4',$signed)

    $output = Join-Path $PSScriptRoot "健身计时-$version.apk"
    Copy-Item -LiteralPath $signed -Destination $output -Force
    Write-Output $output
} finally {
    Pop-Location
    $env:JAVA_HOME = $previousJdk
    Remove-Item Env:WORKOUT_SIGNING_PASSWORD -ErrorAction SilentlyContinue
}
