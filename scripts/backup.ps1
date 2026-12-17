param(
    [string]$BackupDir = ""
)

$ErrorActionPreference = "Stop"
$AppHome = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
Set-Location -LiteralPath $AppHome

if ($env:JAR_FILE) {
    $JarPath = $env:JAR_FILE
} elseif (Test-Path -LiteralPath (Join-Path $AppHome "litedoc-server.jar")) {
    $JarPath = Join-Path $AppHome "litedoc-server.jar"
} elseif (Test-Path -LiteralPath (Join-Path $AppHome "target\litedoc-server.jar")) {
    $JarPath = Join-Path $AppHome "target\litedoc-server.jar"
} else {
    throw "未找到 litedoc-server.jar"
}

if (-not $env:STORAGE_ROOT) { $env:STORAGE_ROOT = Join-Path $AppHome "data" }
if (-not $env:SQLITE_PATH) { $env:SQLITE_PATH = Join-Path $env:STORAGE_ROOT "litedoc.db" }
if (-not $BackupDir) {
    $BackupDir = if ($env:BACKUP_DIR) { $env:BACKUP_DIR } else { Join-Path $env:STORAGE_ROOT "backups" }
}

Write-Host "[LiteDoc] 正在备份数据库、Git 仓库和最新原始文件..."
& java -jar $JarPath --backup $BackupDir
if ($LASTEXITCODE -ne 0) { throw "备份失败" }
Write-Host "[LiteDoc] 备份完成。"
