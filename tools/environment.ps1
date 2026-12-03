param([string]$PathsFile = (Join-Path $PSScriptRoot 'paths.json'))

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path $PSScriptRoot -Parent
$paths = Get-Content -Raw -LiteralPath $PathsFile | ConvertFrom-Json
$toolchain = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'toolchain.json') | ConvertFrom-Json
function Assert-ExternalPath([string]$Path) {
    if (![IO.Path]::IsPathFullyQualified($Path)) { throw 'Työkalu- ja tulospolkujen tulee olla absoluuttisia.' }
    $resolved = [IO.Path]::GetFullPath($Path).TrimEnd('\', '/')
    if ($resolved -eq $projectRoot -or $resolved.StartsWith($projectRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
        throw 'Työkalut ja tulokset eivät saa sijaita lähdepuussa.'
    }
    return $resolved
}
$toolsRoot = Assert-ExternalPath $paths.toolsRoot
$buildRoot = Assert-ExternalPath $paths.buildRoot
$env:JAVA_HOME = Join-Path $toolsRoot $toolchain.jdk.directory
$env:ANDROID_HOME = Join-Path $toolsRoot 'android-sdk'
$env:ANDROID_USER_HOME = Join-Path $buildRoot 'android-user'
$env:GRADLE_USER_HOME = Join-Path $buildRoot 'gradle-home'
$env:PATH = "$env:JAVA_HOME/bin;$env:PATH"
New-Item -ItemType Directory -Force $env:ANDROID_USER_HOME, $env:GRADLE_USER_HOME | Out-Null
