# LunarAuthProxy（窗口名 AccountBridge）v1.2

一个本地 Minecraft 登录代理：让客户端用**启动器已经登录的身份**进入目标服务器。

它对客户端伪装成离线服，对目标服则用启动器传入的 `--username / --uuid / --accessToken`
（以及外置登录注入的 authlib-injector 地址）完成 Yggdrasil / Mojang 认证。

- 项目名：LunarAuthProxy
- 窗口名：AccountBridge
- 版本：v1.2
- 不绑定 Lunar Client，也不绑定 LittleSkin：任何启动器、任何 Yggdrasil API、Mojang 正版、离线服都能用。
- 版本 JSON 是**独立的 v1.2**，不继承 26.3；PCL 只借用 26.3 的资源索引（id 34）做文件完整性检查。

## 原理

```
任意客户端 / 启动器
      │ 127.0.0.1:<本地端口>
      ▼
AccountBridge（本代理）
      │ AES/CFB8 + 服务器压缩
      ▼
目标服务器
```

- 对客户端：不发 `EncryptionRequest`，客户端认为自己在进离线服；
- 对目标服：用启动器传入的令牌执行
  `Login Start → EncryptionRequest → Yggdrasil/Mojang join → EncryptionResponse`；
- 目标服返回的 `Set Compression` / `Login Success` 原样转给客户端，之后按帧透传；
- 两边压缩阈值相同，压缩体不解压、不重压；
- status ping 也会转发。

## 支持范围

- **启动器**：只要按标准 Minecraft 参数传 `--username / --uuid / --accessToken`；
  外置登录时带 `-javaagent:...authlib-injector.jar=<API>` 即可自动识别。
- **认证**：任意 authlib-injector / Yggdrasil API（LittleSkin、其他皮肤站）、Mojang 正版、离线服。
- **版本**：登录包格式覆盖 1.7–26.3，但代理**不做版本转换**：
  - 客户端选的版本必须和目标服一致；
  - 1.8.9 客户端进 26.3 服需要服务端 ViaVersion/ViaBackwards，不属于代理功能。
- **聊天签名**：目标服需要 `enforce-secure-profile=false`（Paper 默认；代理拿不到外置登录的签名密钥）。
- **皮肤**：客户端读自己皮肤时可能仍走 Mojang 接口，别人看你正常；服务端皮肤插件可解。

## 图形界面

启动后会打开 **AccountBridge** 窗口：

- 上方是端口映射表：`127.0.0.1:<本地端口> → 目标服务器:端口`
  - 添加 / 编辑 / 删除，双击行也可以编辑；
  - 每行最右侧的「复制」会复制该行的 `127.0.0.1:本地端口`，直接粘贴到客户端即可；
  - 可以全部删空；没有映射时启动只会提示，不报错，之后随时再加；
- **单实例**：已经有一个 AccountBridge 在运行时，重复启动会取消本次并弹窗提示；
- 认证**自动跟随启动器**：
  - 启动器注入 authlib-injector → 用它给的 API；
  - 否则 Microsoft 令牌自动走 Mojang；
  - 其余回退默认地址（LittleSkin）；
  - 只有特殊服务商才需要手动覆盖：在 `options.txt` 里设 `lunarAuthProxy.authServer`；
- 下方是实时日志；
- 「保存并应用」会立即重绑端口并写回配置，不用重启代理；
- 「停止代理」退出进程。

窗口标题和顶部显示的是 **AccountBridge v1.2**。

## 配置

配置写在版本目录的 **`options.txt`** 里，键统一加 `lunarAuthProxy.` 前缀。
下面是**示例**，不是默认值：

```text
lunarAuthProxy.listen.25565:play.simpfun.cn:26909
lunarAuthProxy.listen.25566:example.com:25565
lunarAuthProxy.authServer:
lunarAuthProxy.headless:false
```

- 首次启动**不会预置任何端口映射**，只在窗口里添加；没有映射也能正常打开窗口。
- 格式是 `键:值`，第一个冒号之后都属于值，所以 `host:port`、`https://...` 不会被截断。
- 图形界面负责编辑端口映射；`authServer` 是可选覆盖，一般留空自动跟随启动器。
- 旧版 `config.properties` 会在第一次启动时自动迁移，原文件改名为 `.bak`。
- 注意：在 PCL 的「游戏设置」里改这个版本时，PCL 可能重写 `options.txt` 并丢掉自定义键；
  这个版本不启动游戏，一般不用进游戏设置。

## 安装到 PCL

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\install.ps1
```

安装后 PCL 版本列表里选择 **LunarAuthProxy v1.2**，账号选择对应的外置登录/正版账号，启动。
客户端里连接 `127.0.0.1:<本地端口>`。

> 版本 JSON 是独立的 v1.2：没有 `inheritsFrom`，也没有 `jar: 26.3`。
> `clientVersion: 26.3` 只是告诉 PCL 底层 MC 版本（整合包/资源/Java 用），
> `assetIndex` 借用资源索引 id 34；窗口和版本列表显示仍然是 v1.2。

## 打包给别人用

**不要用 PCL 的「导出整合包」发代理。** PCL 导出的是 Modrinth 格式整合包，
安装时按 `dependencies.minecraft` 重新生成版本 JSON（见 PCL 源码
`PageInstanceExport.xaml.vb` 与 `ModDownloadLib.vb`），自定义的 `mainClass` 不会保留。
即使 `clientVersion: 26.3` 修掉了“下载原版 1.2 失败”，对方装出来的也只是一个
纯 26.3 实例，不是 AccountBridge。版本隔离时导出的 overrides 里可能带着代理
jar/json，但导入时它们只是普通文件，甚至可能因同名 JSON 触发“版本已存在”。

现成下载（GitHub Release）：

<https://github.com/ssbx5972/LunarAuthProxy/releases/download/v1.2.1/LunarAuthProxy-v1.2-pack.zip>

`build.ps1` 会额外生成：

```text
dist/LunarAuthProxy-v1.2-版本包.zip
```

用法：

1. 把 zip 直接拖进 PCL；
2. PCL 识别为「压缩包安装」，让你选一个**空文件夹**作为安装目标；
3. 安装完成后，这个文件夹会成为一个新的游戏文件夹，版本列表里出现
   `LunarAuthProxy v1.2`；
4. 选它、选账号、启动，AccountBridge 窗口就会打开。

说明：

- 包内结构是 `.minecraft/versions/LunarAuthProxy v1.2/`，包含 jar、json 和 `PCL/Setup.ini`；
- 版本 JSON 里的 `clientVersion: 26.3` 只是底层底座提示，PCL 不会把它当成
  Minecraft 1.2，也不会去下载 1.2；
- `PCL/Setup.ini` 里写了 `VersionAdvanceAssetsV2:True`，PCL 启动时**不会补全 26.3 的
  assets**；`libraries` 为空，也不会补库。只有本机没有 Java 17+ 时，PCL 才会下载一次 Java；
- 对方第一次启动时不会预置端口映射，窗口里点「添加映射」即可；
- 如果对方已经有自己的 `.minecraft`，也可以手动把包里的
  `versions/LunarAuthProxy v1.2` 整个文件夹复制到自己的 `.minecraft/versions` 下。

## 发布到 GitHub

版本 JSON 的 `downloads.client.url` 可以是任意 HTTPS 地址。当前发布页：

<https://github.com/ssbx5972/LunarAuthProxy/releases/tag/v1.2.1>

发布到 GitHub Release 后这样构建：

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1 -DownloadUrl "https://github.com/ssbx5972/LunarAuthProxy/releases/download/v1.2.1/LunarAuthProxy-v1.2.jar"
```

- PCL 只在本地 `<version>.jar` 缺失或 sha1 不匹配时才用这个地址下载；
- 版本包里仍然带着 jar，所以对方离线也能用；
- Release 资产：`LunarAuthProxy-v1.2.jar`、`LunarAuthProxy-v1.2-pack.zip`；
- 仓库必须是**公开**的，否则 PCL 匿名下载会 401/404。

> Modrinth 包的 `files[].downloads` 也能填自定义地址，但那只是附加文件，
> 不会改变 PCL 安装出来的版本 `mainClass`。代理本体不要走 Modrinth 包。

## 其他启动器

代理本身与启动器无关。其他启动器有两种接法：

1. 复制 `dist/versions/LunarAuthProxy v1.2` 的版本 JSON 结构到它的 `.minecraft/versions`，
   把 `mainClass` 指到 `com.lunarauth.proxy.Main`，代理 jar 作为本地 library；
2. 直接由启动器执行：

```text
java -cp proxy.jar com.lunarauth.proxy.Main --username <角色名> --uuid <UUID> --accessToken <令牌>
```

启动器必须把账号令牌传进来；纯离线账号没有令牌，只能连离线服。
外置登录启动器通常会额外注入 authlib-injector，AccountBridge 会自动读取它的 API 地址。

## 启动参数探针

`LunarAuthProbe-v1.2` 用来确认启动器实际传了什么：

- PCL 选 **LunarAuthProbe-v1.2** + 对应账号启动；
- 窗口显示 argv、JVM 参数、身份、token 长度、authlib-injector 地址；
- 并尝试用拿到的 token 调一次 join，判断令牌是否有效、是否绑定角色；
- 结果写到版本目录 `probe.log`。

## 已知限制

- 客户端与目标服版本必须一致；代理不做协议转换。
- 聊天签名需要目标服 `enforce-secure-profile=false`。
- 客户端读自己皮肤可能仍是默认；别人看你正常。
- Forge 的 `\0FML\0` 握手标记不会转发；Lunar 本来也不加载 Forge mod。
- 配置里的目标地址不会解析 SRV，请填真实的 `host:port`。
- Bungee/Velocity 网络请连公开主代理端口，不要连后端服端口。
- 一个代理实例对应启动器当前选中的账号/角色；换身份就在启动器里换账号重启。

## 排错

- `join 失败 HTTP 403`：令牌没绑定角色或账号类型不对；在启动器里重新登录/重选角色。
- `没有读到 accessToken`：启动器用的是离线账号；换成外置登录/正版账号。
- `Address already in use`：本地端口被占用；在 GUI 里换一个端口。
- 提示「AccountBridge 已经在运行」：先关闭已经打开的 AccountBridge 窗口再启动。
  单实例锁在 `%APPDATA%\AccountBridge\instance.lock`，进程退出（包括崩溃）后自动释放。
- 看日志：版本目录下的 `proxy.log`；窗口下方也会实时显示。
