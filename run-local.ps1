<#
  API Gateway 포털 로컬 실행 (gradle bootRun)

    .\run-local.ps1                 # local 프로필: 실제 Knox Agent + 실제 게이트웨이 (config\application-local.yml 필요)
    .\run-local.ps1 -Profile mock   # mock 프로필: 가짜 Knox Agent + fixture 게이트웨이 (키 없이 시연)
    .\run-local.ps1 -SkipFrontend   # 프론트 빌드 생략 (화면은 frontend 에서 npm run dev 로 따로 띄울 때)

  Gradle·JDK 를 찾는 방법은 gradle-local.ps1 참고.
#>
param(
    [ValidateSet('local', 'mock')]
    [string]$Profile = 'local',
    [switch]$SkipFrontend,
    [int]$Port = 8080
)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if ($Profile -eq 'local' -and -not (Test-Path 'config\application-local.yml') -and -not $env:KNOX_SSO_PRIVATE_KEY) {
    Write-Warning "config\application-local.yml 이 없습니다. config\application-local.yml.example 을 복사해 값을 채우세요. (키 없이 보려면 -Profile mock)"
    exit 1
}

$gradleArgs = @('bootRun', "--args=--spring.profiles.active=$Profile --server.port=$Port")
if ($SkipFrontend) { $gradleArgs += '-PskipFrontend' }

Write-Host "profile=$Profile  port=$Port"
& "$PSScriptRoot\gradle-local.ps1" @gradleArgs
exit $LASTEXITCODE
