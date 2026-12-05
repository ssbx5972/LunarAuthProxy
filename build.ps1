param(
    # 版本 JSON 里 downloads.client.url 的地址；默认只是占位，发布到 GitHub 后传入 Release 资产地址。
    [string]$DownloadUrl = "https://example.invalid/lunarauthproxy-v2.0.jar"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

Remove-Item -Recurse -Force build -ErrorAction SilentlyContinue
Remove-Item -Recurse -Force dist -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path build\classes | Out-Null

$sources = Get-ChildItem -Recurse -Filter *.java src | ForEach-Object { $_.FullName }
& javac --release 17 -encoding UTF-8 -d build\classes $sources
if ($LASTEXITCODE -ne 0) { throw "javac 失败" }

New-Item -ItemType Directory -Force -Path dist | Out-Null
& jar --create --file dist\LunarAuthProxy.jar --main-class com.lunarauth.proxy.Main -C build\classes .
if ($LASTEXITCODE -ne 0) { throw "jar 失败" }

$jar = Join-Path $root "dist\LunarAuthProxy.jar"
$sha1 = (Get-FileHash $jar -Algorithm SHA1).Hash.ToLower()
$size = (Get-Item $jar).Length
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

# 独立版本：不再继承 26.3，只借用 26.3 的资源索引供 PCL 做文件检查
$vanilla = Get-Content (Join-Path $env:APPDATA ".minecraft\versions\26.3\26.3.json") -Raw | ConvertFrom-Json
$argumentsJson = $vanilla.arguments | ConvertTo-Json -Depth 30 -Compress
$assetIndexJson = $vanilla.assetIndex | ConvertTo-Json -Depth 10 -Compress
$javaVersionJson = $vanilla.javaVersion | ConvertTo-Json -Depth 10 -Compress
$assets = $vanilla.assets
$now = (Get-Date).ToString("yyyy-MM-ddTHH:mm:sszzz")

$versions = @(
    @{ Id = "LunarAuthProxy v2.0"; Main = "com.lunarauth.proxy.Main"; Info = "AccountBridge 代理" },
    @{ Id = "LunarAuthProbe-v2.0"; Main = "com.lunarauth.proxy.ProbeMain"; Info = "AccountBridge 探针" }
)

foreach ($v in $versions) {
    $id = $v.Id
    $json = @"
{
  "id": "$id",
  "type": "release",
  "clientVersion": "26.3",
  "releaseTime": "$now",
  "time": "$now",
  "complianceLevel": 1,
  "javaVersion": $javaVersionJson,
  "libraries": [],
  "downloads": {
    "client": {
      "sha1": "$sha1",
      "size": $size,
      "url": "$DownloadUrl"
    }
  },
  "arguments": $argumentsJson,
  "assetIndex": $assetIndexJson,
  "assets": "$assets",
  "mainClass": "$($v.Main)"
}
"@
    $dir = "dist\versions\$id"
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    Copy-Item $jar "$dir\$id.jar" -Force
    [System.IO.File]::WriteAllText((Join-Path $root "$dir\$id.json"), $json, $utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $root "versions\$id.json"), $json, $utf8NoBom)

    # PCL 版本设置：关闭资源文件校验，避免启动时补全 26.3 的 487MB assets。
    # 同时缓存正确的 VanillaName，防止 PCL 从版本名里再次误读出 1.2。
    $pclDir = Join-Path $dir "PCL"
    New-Item -ItemType Directory -Force -Path $pclDir | Out-Null
    $setupIni = @"
VersionVanillaName:26.3
VersionVanilla:26.3.0
VersionAdvanceAssetsV2:True
VersionArgumentIndieV2:True
Info:$($v.Info)
"@
    [System.IO.File]::WriteAllText((Join-Path $pclDir "Setup.ini"), $setupIni, $utf8NoBom)
}

# 版本包：PCL 的「导出整合包」不会带上 versions 文件夹，
# 这里单独打一个带 versions/LunarAuthProxy v2.0/ 的压缩包，
# 别人拖进 PCL 会走「压缩包安装」，解压成一个新的游戏文件夹并出现该版本。
$stagingDir = "dist\pack-staging"
$packVersionDir = Join-Path $stagingDir ".minecraft\versions\LunarAuthProxy v2.0"
New-Item -ItemType Directory -Force -Path $packVersionDir | Out-Null
Copy-Item "dist\versions\LunarAuthProxy v2.0\LunarAuthProxy v2.0.jar" $packVersionDir -Force
Copy-Item "dist\versions\LunarAuthProxy v2.0\LunarAuthProxy v2.0.json" $packVersionDir -Force
Copy-Item "dist\versions\LunarAuthProxy v2.0\PCL" $packVersionDir -Recurse -Force

$packZip = Join-Path $root "dist\LunarAuthProxy-v2.0-pack.zip"
Remove-Item $packZip -Force -ErrorAction SilentlyContinue
& jar --create --file $packZip --no-manifest -C $stagingDir .
if ($LASTEXITCODE -ne 0) { throw "jar 打包失败" }
Remove-Item -Recurse -Force $stagingDir

Write-Host "构建完成：$root\dist"
Write-Host "版本 jar sha1: $sha1"
Write-Host "版本包：$packZip"
