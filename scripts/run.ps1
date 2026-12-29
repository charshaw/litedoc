param(
    [switch]$NoBuild
)

$ErrorActionPreference = "Stop"
$AppHome = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Set-Location -LiteralPath $AppHome

function Build-Frontend {
    $frontendDir = Join-Path $AppHome "frontend"
    if (-not (Test-Path -LiteralPath (Join-Path $frontendDir "package.json"))) { return }
    $npm = Get-Command "npm.cmd" -ErrorAction SilentlyContinue
    if (-not $npm) { $npm = Get-Command "npm" -ErrorAction SilentlyContinue }
    if (-not $npm) {
        throw "未找到 Node.js/npm。从源码构建需要安装 Node.js，或使用预构建 JAR 并设置 -NoBuild。"
    }
    Push-Location -LiteralPath $frontendDir
    try {
        if (-not (Test-Path -LiteralPath (Join-Path $frontendDir "node_modules"))) {
            Write-Host "[LiteDoc] 正在安装前端依赖..."
            & $npm.Source ci
            if ($LASTEXITCODE -ne 0) { throw "前端依赖安装失败" }
        }
        Write-Host "[LiteDoc] 正在构建前端..."
        & $npm.Source run build
        if ($LASTEXITCODE -ne 0) { throw "前端构建失败" }
    } finally {
        Pop-Location
    }
}

$shouldBuild = -not $NoBuild -and $env:SKIP_BUILD -ne "1" -and (Test-Path -LiteralPath (Join-Path $AppHome "pom.xml"))
if ($shouldBuild) {
    Build-Frontend
    $mvn = Get-Command "mvn.cmd" -ErrorAction SilentlyContinue
    if (-not $mvn) { $mvn = Get-Command "mvn" -ErrorAction SilentlyContinue }
    if (-not $mvn) {
        throw "未找到 Maven。请使用平台自带 Maven，或使用 -NoBuild 启动已构建的 JAR。"
    }
    Write-Host "[LiteDoc] 正在构建可执行 JAR..."
    & $mvn.Source -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "Maven 构建失败" }
}

if ($env:JAR_FILE) {
    $JarPath = $env:JAR_FILE
} elseif (Test-Path -LiteralPath (Join-Path $AppHome "litedoc-server.jar")) {
    $JarPath = Join-Path $AppHome "litedoc-server.jar"
} elseif (Test-Path -LiteralPath (Join-Path $AppHome "target\litedoc-server.jar")) {
    $JarPath = Join-Path $AppHome "target\litedoc-server.jar"
} else {
    throw "未找到 litedoc-server.jar，请先执行 mvn -DskipTests package。"
}

if (-not $env:SERVER_PORT) { $env:SERVER_PORT = "8080" }
if (-not $env:STORAGE_ROOT) { $env:STORAGE_ROOT = Join-Path $AppHome "data" }
if (-not $env:SQLITE_PATH) { $env:SQLITE_PATH = Join-Path $env:STORAGE_ROOT "litedoc.db" }
if (-not $env:LOG_FILE) { $env:LOG_FILE = Join-Path $AppHome "logs\litedoc.log" }
if (-not $env:SEED_DEMO) { $env:SEED_DEMO = "false" }
if (-not $env:COOKIE_SECURE) { $env:COOKIE_SECURE = "false" }

New-Item -ItemType Directory -Force -Path $env:STORAGE_ROOT | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $env:SQLITE_PATH) | Out-Null
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $env:LOG_FILE) | Out-Null

if (-not $env:ADMIN_PASSWORD -and -not (Test-Path -LiteralPath $env:SQLITE_PATH)) {
    $adminPasswordFile = Join-Path $env:STORAGE_ROOT ".admin_password"
    if (-not (Test-Path -LiteralPath $adminPasswordFile) -or (Get-Item -LiteralPath $adminPasswordFile).Length -lt 8) {
        $bytes = New-Object byte[] 16
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $password = -join ($bytes | ForEach-Object { $_.ToString("x2") })
        Set-Content -LiteralPath $adminPasswordFile -Value $password -Encoding ASCII -NoNewline
    }
    $env:ADMIN_PASSWORD = (Get-Content -LiteralPath $adminPasswordFile -Raw).Trim()
    Write-Host "[LiteDoc] 首次管理员密码已生成: $adminPasswordFile"
}

if (-not $env:JWT_SECRET) {
    $secretFile = Join-Path $env:STORAGE_ROOT ".jwt_secret"
    if (-not (Test-Path -LiteralPath $secretFile) -or (Get-Item -LiteralPath $secretFile).Length -lt 32) {
        $bytes = New-Object byte[] 32
        [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        $secret = -join ($bytes | ForEach-Object { $_.ToString("x2") })
        Set-Content -LiteralPath $secretFile -Value $secret -Encoding ASCII -NoNewline
    }
    $env:JWT_SECRET = (Get-Content -LiteralPath $secretFile -Raw).Trim()
}

$javaOptions = @("-Xms256m", "-Xmx512m")
if ($env:JAVA_OPTS) {
    $javaOptions = $env:JAVA_OPTS -split "\s+" | Where-Object { $_ }
}

Write-Host "[LiteDoc] 启动端口: $($env:SERVER_PORT)"
Write-Host "[LiteDoc] 数据目录: $($env:STORAGE_ROOT)"
Write-Host "[LiteDoc] 访问地址: http://服务器IP:$($env:SERVER_PORT)/sd/"
& java @javaOptions -jar $JarPath

