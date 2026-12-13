# Antigravity Remote (Android)

Android 原生封装客户端，用于移动设备及平板访问 [Antigravity Remote](https://antigravity.google.com/remote)，内置 Gemini 哈基米主题 UI、应用内代理（Mihomo 内核）、网页中英切换自动翻译以及平板横屏分栏布局优化。

## 主要特性

- **Gemini 哈基米视觉与启动动画**：专属应用图标、连接过渡动画与深色主题界面。
- **平板横屏模式适配 (v1.2.0)**：在横屏 / 大屏设备上自动优化主内容与侧边会话栏布局，支持平滑交互与响应式适配。
- **内置应用级代理 (Mihomo)**：支持导入订阅链接 / 节点配置，仅在应用内接管 WebView 代理流量（无需系统级 VPN 权限），支持启动自动连接与节点测速切换。
- **双语切换与网页自动翻译**：支持界面语言切换及远程网页内容自动汉化，同时保留模型名称与代码等技术标识不被误翻。
- **防误触下拉与手势优化**：优化聊天/会话滚动与刷新逻辑，避免误触整页重载。

## 下载安装

前往 [GitHub Releases](https://github.com/StopCodeToTrain/AntigravityRemote/releases) 下载最新版 `AntigravityRemote-v1.2.0.apk`（支持 `arm64-v8a`，Android 8.0+ / API 26+）。

## 本地构建

本仓库不包含体积较大的 `libmihomo.so` 二进制内核及 GeoIP 数据库，构建前请先运行脚本拉取依赖文件。

### 1. 拉取 Mihomo 内核与 Geo 数据

**Windows (PowerShell):**

```powershell
.\scripts\fetch-core.ps1
```

**macOS / Linux:**

```bash
chmod +x scripts/fetch-core.sh
./scripts/fetch-core.sh
```

脚本会自动下载以下文件到对应目录：
- `app/src/main/jniLibs/arm64-v8a/libmihomo.so` (`MetaCubeX/mihomo v1.19.34`)
- `app/src/main/assets/mihomo/Country.mmdb`
- `app/src/main/assets/mihomo/geoip.metadb`

### 2. 配置签名（可选，Release 构建）

Debug 构建可直接运行，无需额外签名配置。如需签名 Release APK，可在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=keystore/release.jks
storePassword=your_store_password
keyAlias=your_key_alias
keyPassword=your_key_password
```

或在环境变量中设置 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`。

### 3. 编译 APK

```bash
# Debug APK
./gradlew assembleDebug

# Release APK
./gradlew assembleRelease
```

输出路径位于 `app/build/outputs/apk/`。
