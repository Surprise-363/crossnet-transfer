param(
    [switch]$SkipBuild,
    [switch]$SkipTests
)

$ErrorActionPreference = 'Stop'
try {
    [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()
    $OutputEncoding = [System.Text.UTF8Encoding]::new()
} catch {
}
$root = Split-Path -Parent $PSScriptRoot
$jdkConfig = Join-Path $root 'jdk-config.cmd'
if (Test-Path $jdkConfig) {
    Get-Content $jdkConfig | ForEach-Object {
        if ($_ -match 'set\s+"JAVA_HOME=([^"]+)"') {
            $env:JAVA_HOME = $Matches[1]
            $env:PATH = "$($Matches[1])\bin;$env:PATH"
        }
    }
    if ($env:JAVA_HOME) { Write-Host "JDK: $env:JAVA_HOME" }
}
$mvn = Join-Path $root 'tools\apache-maven-3.9.9\bin\mvn.cmd'

if (-not $SkipTests) {
    if (-not (Test-Path $mvn)) {
        throw "Maven 未找到：$mvn"
    }

    Write-Host '===== 后端单元/集成测试 ====='
    Push-Location (Join-Path $root 'backend')
    try {
        & $mvn -q test
        if ($LASTEXITCODE -ne 0) { throw '后端测试失败' }
    } finally {
        Pop-Location
    }

    Write-Host '===== 前端单元测试 ====='
    Push-Location (Join-Path $root 'frontend')
    try {
        & npm run test
        if ($LASTEXITCODE -ne 0) { throw '前端测试失败' }
    } finally {
        Pop-Location
    }
}

if (-not $SkipBuild) {
    if (-not (Test-Path $mvn)) {
        throw "Maven 未找到：$mvn"
    }

    Write-Host '===== 构建后端 ====='
    Push-Location (Join-Path $root 'backend')
    try {
        & $mvn -q -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw '后端构建失败' }
    } finally {
        Pop-Location
    }

    Write-Host '===== 构建前端 ====='
    Push-Location (Join-Path $root 'frontend')
    try {
        & npm run build
        if ($LASTEXITCODE -ne 0) { throw '前端构建失败' }
    } finally {
        Pop-Location
    }
}

Write-Host '===== 检查后端健康状态 ====='
$backendUp = $false
try {
    Invoke-WebRequest -Uri 'http://127.0.0.1:8080/api/auth/me' -UseBasicParsing -TimeoutSec 3 | Out-Null
    $backendUp = $true
} catch {
    if ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq 401) {
        $backendUp = $true
    }
}
if (-not $backendUp) {
    throw '后端未运行（http://127.0.0.1:8080）。请先执行 start-backend.cmd。'
}

Write-Host '===== 端到端验收 ====='
& node (Join-Path $root 'scripts\e2e-test.mjs')
if ($LASTEXITCODE -ne 0) { throw '端到端验收失败' }

Write-Host 'VERIFY OK'