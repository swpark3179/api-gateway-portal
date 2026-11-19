<#
  PC 에 설치된 Gradle 로 이 프로젝트의 태스크를 실행한다 (Gradle wrapper 를 두지 않는다).

    .\gradle-local.ps1 test -PskipFrontend
    .\gradle-local.ps1 bootRun --args="--spring.profiles.active=mock"
    .\gradle-local.ps1 jib -Pimage=<레지스트리>/<경로>/api-gateway-portal
    .\gradle-local.ps1 jibBuildTar                # 레지스트리 없이 build\jib-image.tar 생성

  찾는 순서
    Gradle : $env:GRADLE_HOME\bin → PATH 의 gradle → C:\tools\gradle-9.7.1
    JDK 21 : $env:JAVA_HOME → C:\tools\jdk21
    Gradle 홈 : $env:GRADLE_USER_HOME → C:\tools\gradle-home-shiapi (사내 프록시·인증서 설정이 들어 있음)
#>
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    if (Test-Path 'C:\tools\jdk21\bin\java.exe') { $env:JAVA_HOME = 'C:\tools\jdk21' }
}
if (-not $env:GRADLE_USER_HOME -and (Test-Path 'C:\tools\gradle-home-shiapi')) {
    $env:GRADLE_USER_HOME = 'C:\tools\gradle-home-shiapi'
}

$gradle = $null
if ($env:GRADLE_HOME -and (Test-Path "$env:GRADLE_HOME\bin\gradle.bat")) {
    $gradle = "$env:GRADLE_HOME\bin\gradle.bat"
} elseif (Get-Command gradle -ErrorAction SilentlyContinue) {
    $gradle = (Get-Command gradle).Source
} elseif (Test-Path 'C:\tools\gradle-9.7.1\bin\gradle.bat') {
    $gradle = 'C:\tools\gradle-9.7.1\bin\gradle.bat'
}
if (-not $gradle) {
    Write-Error "Gradle 을 찾지 못했습니다. GRADLE_HOME 을 지정하거나 gradle 을 PATH 에 추가하세요. (Gradle 9.x 권장)"
    exit 1
}

Write-Host "gradle=$gradle  JAVA_HOME=$env:JAVA_HOME  GRADLE_USER_HOME=$env:GRADLE_USER_HOME"
& $gradle --console=plain @args
exit $LASTEXITCODE
