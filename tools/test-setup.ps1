<# Isolated failure-path checks. Test artifacts remain in buildRoot. #>
. (Join-Path $PSScriptRoot 'environment.ps1')
$testRoot = Assert-ExternalPath (Join-Path $buildRoot ('setup-tests/' + [Guid]::NewGuid()))
New-Item -ItemType Directory -Force $testRoot | Out-Null
function Expect-SetupFailure($Config, [string]$Expected) {
    $configFile = Join-Path $testRoot ([Guid]::NewGuid().ToString() + '.json')
    $Config | ConvertTo-Json | Set-Content -LiteralPath $configFile
    try {
        & (Join-Path $PSScriptRoot 'setup.ps1') -PathsFile $configFile
        throw 'Virheellinen käyttöönotto hyväksyttiin.'
    } catch {
        if ($_.Exception.Message -notlike "*$Expected*") { throw }
    }
}
$insideSource = Join-Path $projectRoot 'forbidden-setup-test'
Expect-SetupFailure @{toolsRoot=$insideSource;buildRoot=$testRoot} 'eivät saa sijaita lähdepuussa'
if (Test-Path -LiteralPath $insideSource) { throw 'Virheellinen polku ehti luoda hakemiston.' }
$badTools = Join-Path $testRoot 'tools'
$badBuild = Join-Path $testRoot 'build'
$badDownloads = Join-Path $badBuild 'downloads'
New-Item -ItemType Directory -Force $badDownloads | Out-Null
Set-Content -LiteralPath (Join-Path $badDownloads $toolchain.jdk.archive) 'invalid synthetic archive'
Expect-SetupFailure @{toolsRoot=$badTools;buildRoot=$badBuild} 'Tarkistussumma ei täsmää'
if (Test-Path -LiteralPath (Join-Path $badTools $toolchain.jdk.directory)) { throw 'Viallinen arkisto ehti asentua.' }
Write-Output "OK: lähdepuun polku ja väärä SHA-256 hylättiin ennen asennusta. Raporttiaineisto: $testRoot"
