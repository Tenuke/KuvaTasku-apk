<# KuvaTaskun Gradle-ajuri. Kaikki välimuistit ja tulokset jäävät lähdepuun ulkopuolelle. #>
$gradleArguments = @($args)
. (Join-Path $PSScriptRoot 'environment.ps1')
if (!(Test-Path -LiteralPath (Join-Path $env:JAVA_HOME 'bin/java.exe'))) { throw 'JDK puuttuu. Aja tools/setup.ps1.' }
Push-Location $projectRoot
try {
    & (Join-Path $env:JAVA_HOME 'bin/java.exe') -classpath (Join-Path $projectRoot 'gradle/wrapper/gradle-wrapper.jar') org.gradle.wrapper.GradleWrapperMain --project-cache-dir (Join-Path $buildRoot 'project-cache') "-Pkotlin.project.persistent.dir=$(Join-Path $buildRoot 'kotlin')" @gradleArguments
    if ($LASTEXITCODE -ne 0) { throw "Gradle epäonnistui: $LASTEXITCODE" }
} finally { Pop-Location }
