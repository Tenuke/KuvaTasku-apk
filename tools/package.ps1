<# Windows/PowerShell 7. Secrets are a user-bound DPAPI CLIXML outside the repo.
   Never installs debug packages or uninstalls/clears application data. #>
param(
    [string]$SigningFile,
    [string]$Bundletool,
    [string]$NotesFile,
    [switch]$Publish,
    [string]$Serial
)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'environment.ps1')
function Run([string]$Exe, [string[]]$Arguments) {
    $result = & $Exe @Arguments 2>&1
    if ($LASTEXITCODE -ne 0) { throw "Command failed: $Exe ($LASTEXITCODE)" }
    return ($result -join "`n")
}
function GitHub([string[]]$Arguments) {
    # Reuse this user's existing GitHub authentication without logging credentials
    # or storing another plaintext token. Limit GH_TOKEN to this one child call.
    $previousToken = $env:GH_TOKEN
    $previousPrompt = $env:GIT_TERMINAL_PROMPT
    $previousInteractive = $env:GCM_INTERACTIVE
    try {
        if (!$env:GH_TOKEN) {
            $token = & $gh auth token --hostname github.com 2>$null
            if ($LASTEXITCODE -ne 0) {
                $env:GIT_TERMINAL_PROMPT = '0'
                $env:GCM_INTERACTIVE = 'Never'
                $credentialLines = "protocol=https`nhost=github.com`n`n" | git credential fill 2>$null
                if ($LASTEXITCODE -ne 0) { throw 'Existing GitHub authentication unavailable.' }
                $password = $credentialLines | Where-Object { $_.StartsWith('password=') }
                if (!$password) { throw 'GitHub token unavailable.' }
                $token = $password.Substring(9)
            }
            $env:GH_TOKEN = $token
        }
        Run $gh $Arguments
    } finally {
        $env:GH_TOKEN = $previousToken
        $env:GIT_TERMINAL_PROMPT = $previousPrompt
        $env:GCM_INTERACTIVE = $previousInteractive
        $token = $null
        $credentialLines = $null
        $password = $null
    }
}
if (Run git @('-C', $projectRoot, 'status', '--porcelain')) { throw 'Commit/review all source changes before packaging.' }
$origin = Run git @('-C', $projectRoot, 'remote', 'get-url', 'origin')
if ($origin -notin @('https://github.com/Tenuke/KuvaTasku.git', 'git@github.com:Tenuke/KuvaTasku.git')) { throw 'Unexpected origin.' }
if (!$SigningFile) { $SigningFile = Join-Path $toolsRoot 'signing/release.clixml' }
$SigningFile = Assert-ExternalPath $SigningFile
if (!$Bundletool) { $Bundletool = Join-Path $toolsRoot 'bundletool/bundletool-all-1.18.3.jar' }
if (!(Test-Path -LiteralPath $Bundletool)) { throw 'Install bundletool as documented in tools/README.md.' }
if ((Get-FileHash $Bundletool).Hash.ToLowerInvariant() -ne 'a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29') { throw 'Unapproved bundletool checksum.' }
$config = Import-Clixml -LiteralPath $SigningFile
$keyFile = Assert-ExternalPath $config.storeFile
if ($config.credential -isnot [PSCredential]) { throw 'Signing config requires a DPAPI PSCredential.' }
$expected = '4288863994343e407f4ccf058b971c209973865e9f3137c9d4df4534fcd14edf'
$java = Join-Path $env:JAVA_HOME 'bin/java.exe'
$bt = Join-Path $env:ANDROID_HOME 'build-tools/37.0.0'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'
$source = Run git @('-C', $projectRoot, 'rev-parse', 'HEAD')
$gradleText = Get-Content -Raw (Join-Path $projectRoot 'app/build.gradle.kts')
$version = [regex]::Match($gradleText, 'versionName = "([^"]+)"').Groups[1].Value
$code = [regex]::Match($gradleText, 'versionCode = (\d+)').Groups[1].Value
if (!$version -or !$code) { throw 'Version unavailable.' }
$remoteTags = Run git @('-C', $projectRoot, 'ls-remote', '--tags', 'origin')
$publishedCodes = @([regex]::Matches($remoteTags, 'refs/tags/v\d+\.\d+-(\d+)(?:\^\{\})?(?=\s|$)') | ForEach-Object { [int]$_.Groups[1].Value })
if ($publishedCodes.Count -and [int]$code -le ($publishedCodes | Measure-Object -Maximum).Maximum) { throw 'Increase versionCode before creating another package.' }
$tag = "v$version-$code"
$out = Join-Path $buildRoot "packages/$tag"
if (Test-Path -LiteralPath $out) { throw 'Package directory already exists; preserve previous artifacts.' }
if ($Publish) {
    $gh = (Get-Command gh -ErrorAction SilentlyContinue).Source
    if (!$gh) { $gh = Join-Path $toolsRoot 'github-cli/2.106.0/bin/gh.exe' }
    if (!(Test-Path -LiteralPath $gh)) { throw 'GitHub CLI missing; see tools/README.md.' }
    if ((GitHub @('api', 'repos/Tenuke/KuvaTasku', '--jq', '.private')) -ne 'true') { throw 'Private KuvaTasku repository access not verified.' }
    if (!$NotesFile -or !(Test-Path -LiteralPath $NotesFile)) { throw 'Publication requires reviewed release notes.' }
}
$secretNames = @('STORE_FILE', 'STORE_PASSWORD', 'KEY_ALIAS', 'KEY_PASSWORD')
$old = @{}
foreach ($name in $secretNames) { $old[$name] = [Environment]::GetEnvironmentVariable("KUVATASKU_RELEASE_$name") }
try {
    $env:KUVATASKU_RELEASE_STORE_FILE = $keyFile
    $env:KUVATASKU_RELEASE_STORE_PASSWORD = $config.credential.GetNetworkCredential().Password
    $env:KUVATASKU_RELEASE_KEY_ALIAS = $config.credential.UserName
    $env:KUVATASKU_RELEASE_KEY_PASSWORD = $config.credential.GetNetworkCredential().Password
    # Verify the existing identity before invoking Gradle; never generate a replacement.
    $cert = Run (Join-Path $env:JAVA_HOME 'bin/keytool.exe') @('-exportcert', '-keystore', $keyFile, '-alias', $env:KUVATASKU_RELEASE_KEY_ALIAS, '-storepass:env', 'KUVATASKU_RELEASE_STORE_PASSWORD', '-rfc')
    $x509 = [Security.Cryptography.X509Certificates.X509Certificate2]::CreateFromPem($cert)
    if ($x509.GetCertHashString('SHA256').ToLowerInvariant() -ne $expected) { throw 'Signing identity mismatch.' }
    & (Join-Path $PSScriptRoot 'gradle.ps1') :app:assembleRelease :app:bundleRelease :app:lintRelease --no-daemon --console=plain
    New-Item -ItemType Directory -Path $out | Out-Null
    $apk = Join-Path $out "KuvaTasku-$version-$code-release.apk"
    $aab = Join-Path $out "KuvaTasku-$version-$code-release.aab"
    Copy-Item (Join-Path $buildRoot 'current/app/outputs/apk/release/app-release.apk') $apk
    Copy-Item (Join-Path $buildRoot 'current/app/outputs/bundle/release/app-release.aab') $aab
    $sig = Run (Join-Path $bt 'apksigner.bat') @('verify', '--verbose', '--print-certs', $apk)
    if ($sig -notmatch "certificate SHA-256 digest: $expected") { throw 'APK signature mismatch.' }
    $badging = Run (Join-Path $bt 'aapt.exe') @('dump', 'badging', $apk)
    if ($badging -notmatch "name='fi.kuvatasku' versionCode='$code' versionName='$version'" -or $badging -match 'application-debuggable') { throw 'APK version or debug flag invalid.' }
    $jarResult = Run (Join-Path $env:JAVA_HOME 'bin/jarsigner.exe') @('-J-Duser.language=en', '-verify', $aab)
    if ($jarResult -notmatch 'jar verified' -or $jarResult -match 'unsigned entries') { throw 'AAB signature not verified for all entries.' }
    $jarCert = Run (Join-Path $env:JAVA_HOME 'bin/keytool.exe') @('-printcert', '-jarfile', $aab, '-rfc')
    $bundleCert = [Security.Cryptography.X509Certificates.X509Certificate2]::CreateFromPem($jarCert)
    if ($bundleCert.GetCertHashString('SHA256').ToLowerInvariant() -ne $expected) { throw 'AAB signature mismatch.' }
    Run $java @('-jar', $Bundletool, 'validate', "--bundle=$aab") | Out-Null
    $manifest = Run $java @('-jar', $Bundletool, 'dump', 'manifest', "--bundle=$aab", '--module=base')
    [xml]$xml = $manifest
    $ns = 'http://schemas.android.com/apk/res/android'
    if ($xml.manifest.package -ne 'fi.kuvatasku' -or $xml.manifest.GetAttribute('versionCode', $ns) -ne $code -or $xml.manifest.GetAttribute('versionName', $ns) -ne $version -or $xml.manifest.application.GetAttribute('debuggable', $ns) -in @('true', '1')) { throw 'AAB manifest invalid.' }
    $sums = foreach ($file in @($apk, $aab)) { "$( (Get-FileHash $file -Algorithm SHA256).Hash.ToLowerInvariant())  $([IO.Path]::GetFileName($file))" }
    $checksum = Join-Path $out 'SHA256SUMS.txt'
    $sums | Set-Content -Encoding utf8 $checksum
    if ((Run git @('-C', $projectRoot, 'status', '--porcelain')) -or (Run git @('-C', $projectRoot, 'rev-parse', 'HEAD')) -ne $source) { throw 'Sources changed while building; do not install or publish.' }
    $installation = 'ei tehty: käyttövalmista puhelinta ei löytynyt'
    $devices = Run $adb @('devices')
    $connected = @([regex]::Matches($devices, '(?m)^([^\s]+)\s+device\s*$') | ForEach-Object { $_.Groups[1].Value })
    if (!$Serial -and $connected.Count -eq 1) { $Serial = $connected[0] }
    if (!$Serial -and $connected.Count -gt 1) { throw 'Multiple devices: specify -Serial.' }
    if ($Serial) {
        if ($Serial -notin $connected) { throw 'Selected device unavailable.' }
        # Compare installed certificate before the data-preserving update.
        $deviceInfo = Run $adb @('-s', $Serial, 'shell', 'dumpsys', 'package', 'fi.kuvatasku')
        $installedCode = [regex]::Match($deviceInfo, 'versionCode=(\d+)').Groups[1].Value
        if (!$installedCode -or [int]$code -le [int]$installedCode) { throw 'Update requires a greater versionCode than the installed app.' }
        $remote = Run $adb @('-s', $Serial, 'shell', 'pm', 'path', 'fi.kuvatasku')
        if ($remote -notmatch '(?m)^package:(.+base.apk)') { throw 'Existing installation unavailable; update only.' }
        $installed = Join-Path $out 'installed-before.apk'
        Run $adb @('-s', $Serial, 'pull', $Matches[1].Trim(), $installed) | Out-Null
        $installedSig = Run (Join-Path $bt 'apksigner.bat') @('verify', '--print-certs', $installed)
        if ($installedSig -notmatch "certificate SHA-256 digest: $expected") { throw 'Installed identity mismatch.' }
        Remove-Item -LiteralPath $installed
        $result = Run $adb @('-s', $Serial, 'install', '-r', $apk)
        if ($result -notmatch 'Success') { throw 'Installation did not report Success.' }
        $after = Run $adb @('-s', $Serial, 'shell', 'dumpsys', 'package', 'fi.kuvatasku')
        if ($after -notmatch "versionCode=$code\s" -or $after -notmatch "versionName=$([regex]::Escape($version))\s" -or $after -match 'DEBUGGABLE') { throw 'Installed release verification failed.' }
        $installation = "onnistui: $Serial, adb install -r"
    }
    @("Ajankohta: $(Get-Date -Format o)", "Lähde: $source", "Versio: $version (koonti $code)", 'Koonti: APK/AAB, allekirjoitus, versiot, ei debuggable, bundletool validate, lintRelease, SHA-256 OK', "Asennus: $installation", 'Puhelinkoe: ei tehty', 'Play Console / Play-kelpoisuus: ei varmennettu; nykyinen varmenne on Android Debug') | Set-Content (Join-Path $out 'verification.txt')
    if ($Publish) {
        Run git @('-C', $projectRoot, 'push', 'origin', 'HEAD') | Out-Null
        # Create the exact source ref before making a draft: a draft release
        # must not depend on GitHub materializing its tag only when published.
        # Neither an existing local tag nor a published tag is replaced.
        Run git @('-C', $projectRoot, 'tag', '--no-sign', $tag, $source) | Out-Null
        Run git @('-C', $projectRoot, 'push', 'origin', "refs/tags/$tag") | Out-Null
        $combinedNotes = Join-Path $out 'release-notes.md'
        @((Get-Content -Raw $NotesFile), '', 'Android 13 / API 33+, targetSdk 37.', 'Release-koonti; nykyinen pysyvä Android Debug -varmenne säilytetty päivitysyhteensopivuuden vuoksi. Play-julkaisukelpoisuutta ei ole varmennettu.', '', (Get-Content -Raw (Join-Path $out 'verification.txt'))) | Set-Content $combinedNotes
        GitHub @('release', 'create', $tag, $apk, $aab, $checksum, '--repo', 'Tenuke/KuvaTasku', '--verify-tag', '--title', "KuvaTasku $version (koonti $code)", '--notes-file', $combinedNotes, '--draft') | Out-Null
        $tagObject = GitHub @('api', "repos/Tenuke/KuvaTasku/git/ref/tags/$tag", '--jq', '.object | [.type, .sha] | @tsv')
        $tagParts = $tagObject -split "`t", 2
        $tagSource = if ($tagParts[0] -eq 'tag') {
            GitHub @('api', "repos/Tenuke/KuvaTasku/git/tags/$($tagParts[1])", '--jq', '.object.sha')
        } else {
            $tagParts[1]
        }
        if ($tagSource -ne $source) { throw 'Release tag source mismatch; release remains draft.' }
        $assets = (GitHub @('release', 'view', $tag, '--repo', 'Tenuke/KuvaTasku', '--json', 'assets') | ConvertFrom-Json).assets
        foreach ($file in @($apk, $aab, $checksum)) {
            $asset = @($assets | Where-Object name -eq ([IO.Path]::GetFileName($file)))
            if ($asset.Count -ne 1 -or $asset[0].state -ne 'uploaded' -or $asset[0].size -ne (Get-Item $file).Length) { throw 'GitHub asset state/size mismatch; release remains draft.' }
        }
        $download = Join-Path $out 'github-verification'
        GitHub @('release', 'download', $tag, '--repo', 'Tenuke/KuvaTasku', '--dir', $download) | Out-Null
        foreach ($file in @($apk, $aab, $checksum)) {
            $back = Join-Path $download ([IO.Path]::GetFileName($file))
            if ((Get-Item $file).Length -ne (Get-Item $back).Length -or (Get-FileHash $file).Hash -ne (Get-FileHash $back).Hash) { throw 'GitHub artifact mismatch; release remains draft.' }
        }
        GitHub @('release', 'edit', $tag, '--repo', 'Tenuke/KuvaTasku', '--draft=false') | Out-Null
        $published = GitHub @('release', 'view', $tag, '--repo', 'Tenuke/KuvaTasku', '--json', 'isDraft,tagName,url') | ConvertFrom-Json
        if ($published.isDraft -or $published.tagName -ne $tag) { throw 'Published release state not verified.' }
        "Julkaisu: $($published.url)" | Add-Content (Join-Path $out 'verification.txt')
    }
    Get-Content (Join-Path $out 'verification.txt')
} finally {
    foreach ($name in $secretNames) { [Environment]::SetEnvironmentVariable("KUVATASKU_RELEASE_$name", $old[$name]) }
}
