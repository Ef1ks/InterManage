# Buduje kolektor na Androida i kladzie go w zasobach serwera (backend/src/main/resources/collector):
#   .\build.ps1
#
# Wersja jest w app/build.gradle.kts (appVersion). Wyzsza niz na kolektorach = pobiora ja po wdrozeniu serwera.
# Potrzebny jest klucz podpisu (keystore.properties, patrz README.md) i Java 21 lub nowsza w JAVA_HOME.

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$server = Join-Path $root '..\backend\src\main\resources\collector'
$name = 'retilo-kolektor.apk'

if (-not (Test-Path (Join-Path $root 'keystore.properties'))) {
    throw 'Brak keystore.properties. Bez tego samego klucza podpisu kolektory nie przyjma nowej wersji.'
}
$gradle = Get-Content (Join-Path $root 'app\build.gradle.kts') -Raw
if ($gradle -notmatch 'appVersion = "(\d+\.\d+\.\d+)"') { throw 'Nie ma wersji w app\build.gradle.kts' }
$version = $Matches[1]

Push-Location $root
try {
    & .\gradlew.bat --no-daemon testDebugUnitTest assembleRelease
    if ($LASTEXITCODE -ne 0) { throw 'Budowanie sie nie udalo' }
} finally {
    Pop-Location
}

Copy-Item (Join-Path $root 'app\build\outputs\apk\release\app-release.apk') (Join-Path $server $name) -Force
[IO.File]::WriteAllText((Join-Path $server 'android.properties'), "version=$version`nfiles=$name`n")
Write-Output "Gotowe: kolektor na Androida $version"
