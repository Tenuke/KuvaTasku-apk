<# Windows x64 / PowerShell 7. Downloads and extraction stay outside sources.
   Existing tools and signing keys are never replaced or removed. #>
param(
    [string]$PathsFile = (Join-Path $PSScriptRoot 'paths.json'),
    [switch]$Check,
    [switch]$AcceptAndroidLicenses
)
. (Join-Path $PSScriptRoot 'environment.ps1') -PathsFile $PathsFile

function Get-VerifiedArchive($Package, [string]$Name) {
    $downloadRoot = Assert-ExternalPath (Join-Path $buildRoot 'downloads')
    New-Item -ItemType Directory -Force $downloadRoot | Out-Null
    $archive = Join-Path $downloadRoot $Name
    if (!(Test-Path -LiteralPath $archive)) {
        Invoke-WebRequest -Uri $Package.url -OutFile $archive
    }
    if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $Package.sha256) {
        throw "Tarkistussumma ei täsmää: $archive. Tiedostoa ei purettu."
    }
    return $archive
}

if (!(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) {
    if ($Check) { throw 'JDK puuttuu. Aja tools/setup.ps1.' }
    if (Test-Path -LiteralPath $env:JAVA_HOME) { throw 'JDK-kohde on keskeneräinen; sitä ei korvata automaattisesti.' }
    $archive = Get-VerifiedArchive $toolchain.jdk $toolchain.jdk.archive
    $stage = Assert-ExternalPath (Join-Path $toolsRoot ('setup-jdk-' + [Guid]::NewGuid()))
    Expand-Archive -LiteralPath $archive -DestinationPath $stage
    $jdkSource = @(Get-ChildItem -LiteralPath $stage -Directory | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin/java.exe') })
    if ($jdkSource.Count -ne 1) { throw 'JDK-paketin rakenne ei vastaa odotettua.' }
    New-Item -ItemType Directory -Force (Split-Path $env:JAVA_HOME -Parent) | Out-Null
    $target = Assert-ExternalPath $env:JAVA_HOME
    $source = Assert-ExternalPath $jdkSource[0].FullName
    Move-Item -LiteralPath $source -Destination $target
}
$javaRelease = Get-Content -Raw -LiteralPath (Join-Path $env:JAVA_HOME 'release')
if (!$javaRelease.Contains('JAVA_VERSION="' + $toolchain.jdk.version + '"')) { throw 'Asennettu JDK-versio ei vastaa toolchain.json-asetusta.' }

if ($Check) {
    foreach ($relative in $toolchain.sdkFiles) {
        if (!(Test-Path -LiteralPath (Join-Path $env:ANDROID_HOME $relative))) { throw "SDK-komponentti puuttuu: $relative" }
    }
    Write-Output "JDK $($toolchain.jdk.version), SDK ja ulkoiset polut kunnossa. Allekirjoitusavaimia ei tarkistettu tai muutettu."
    exit 0
}

$sdkManager = Join-Path $env:ANDROID_HOME ($toolchain.sdkFiles[0])
if (!(Test-Path -LiteralPath $sdkManager)) {
    $archive = Get-VerifiedArchive $toolchain.androidCommandLineTools $toolchain.androidCommandLineTools.archive
    $bootstrap = Assert-ExternalPath (Join-Path $env:ANDROID_HOME $toolchain.androidCommandLineTools.bootstrapDirectory)
    if (!(Test-Path -LiteralPath $bootstrap)) {
        $stage = Assert-ExternalPath (Join-Path $toolsRoot ('setup-sdk-' + [Guid]::NewGuid()))
        Expand-Archive -LiteralPath $archive -DestinationPath $stage
        $source = Assert-ExternalPath (Join-Path $stage 'cmdline-tools')
        New-Item -ItemType Directory -Force (Split-Path $bootstrap -Parent) | Out-Null
        Move-Item -LiteralPath $source -Destination $bootstrap
    }
    $sdkManager = Join-Path $bootstrap 'bin/sdkmanager.bat'
}
if ($AcceptAndroidLicenses) {
    # Explicit opt-in for unattended setup; otherwise sdkmanager asks interactively.
    (1..100 | ForEach-Object { 'y' }) | & $sdkManager "--sdk_root=$env:ANDROID_HOME" --licenses
    if ($LASTEXITCODE -ne 0) { throw 'Android-lisenssien käsittely epäonnistui.' }
}
& $sdkManager "--sdk_root=$env:ANDROID_HOME" @($toolchain.sdkPackages)
if ($LASTEXITCODE -ne 0) { throw 'SDK-pakettien asennus epäonnistui.' }
foreach ($relative in $toolchain.sdkFiles) {
    if (!(Test-Path -LiteralPath (Join-Path $env:ANDROID_HOME $relative))) { throw "Asennuksen varmennus epäonnistui: $relative" }
}
Write-Output 'Työkalut asennettu. Gradle-jakelun lataa ja varmentaa tools/gradle.ps1 ensimmäisellä ajolla.'
