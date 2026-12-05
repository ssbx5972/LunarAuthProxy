$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$minecraft = Join-Path $env:APPDATA ".minecraft"

foreach ($id in @("LunarAuthProxy v2.0", "LunarAuthProbe-v2.0")) {
    $src = Join-Path $root "dist\versions\$id"
    $dst = Join-Path $minecraft "versions\$id"
    New-Item -ItemType Directory -Force -Path $dst | Out-Null
    Copy-Item (Join-Path $src "*.jar") $dst -Force
    Copy-Item (Join-Path $src "*.json") $dst -Force

    $srcPcl = Join-Path $src "PCL"
    if (Test-Path $srcPcl) {
        $dstPcl = Join-Path $dst "PCL"
        New-Item -ItemType Directory -Force -Path $dstPcl | Out-Null
        Copy-Item (Join-Path $srcPcl "*") $dstPcl -Recurse -Force
    }
    Write-Host "已安装版本 $id -> $dst"
}

# 从 v1.2 升级时保留原来的端口映射；版本包本身不包含 options.txt。
$oldOptions = Join-Path $minecraft "versions\LunarAuthProxy v1.2\options.txt"
$newOptions = Join-Path $minecraft "versions\LunarAuthProxy v2.0\options.txt"
if ((Test-Path $oldOptions) -and -not (Test-Path $newOptions)) {
    Copy-Item $oldOptions $newOptions
    Write-Host "已把 v1.2 的 options.txt 复制到 v2.0（保留端口映射）"
}

Write-Host ""
Write-Host "打开 PCL，刷新版本列表，选择 LunarAuthProxy v2.0。"
