$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$minecraft = Join-Path $env:APPDATA ".minecraft"

foreach ($id in @("LunarAuthProxy v1.2", "LunarAuthProbe-v1.2")) {
    $src = Join-Path $root "dist\versions\$id"
    $dst = Join-Path $minecraft "versions\$id"
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    Copy-Item (Join-Path $src "*.jar") $dst -Force
    Copy-Item (Join-Path $src "*.json") $dst -Force
    Write-Host "已安装版本 $id -> $dst"
}

Write-Host ""
Write-Host "打开 PCL，刷新版本列表，选择 LunarAuthProxy v1.2。"
