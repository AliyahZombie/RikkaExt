<div align="center">
  <img src="docs/icon.png" alt="App 图标" width="100" />
  <h1>RikkaExt</h1>

基于 [RikkaHub](https://github.com/rikkahub/rikkahub) 扩展维护的自用原生 Android LLM 聊天客户端，采用 Jetpack Compose 与 Material 3 Expressive 设计。

[English](README.md) | [繁體中文](README_ZH_TW.md) | 简体中文
</div>

> [!NOTE]
> **RikkaExt** 是基于上游项目 [RikkaHub](https://github.com/rikkahub/rikkahub)（[rikka-ai.com](https://rikka-ai.com/)）的独立分支，与上游官方无关。与本分支相关的问题请在本仓库反馈，不要打扰上游维护者。

## ✨ RikkaExt 扩展与改动

基于上游 RikkaHub `3.5.0`，RikkaExt 包含以下新增与调整：

- 🧹 **精简预设与依赖**：移除内置赞助商提供商、推荐入口与 Firebase 依赖，升级时自动清理未修改的旧赞助预设并保留自定义配置。
- 🎙️ **音视频输入与录音**：支持应用内录音、音视频附件上传与系统分享接入，并在各模型提供商间统一编码传递。
- 🖼️ **工具返回图片**：新增网络与工作区图片读取工具，支持在 Google、OpenAI 等提供商中将工具返回的图片直接传给模型。
- 🔎 **搜索结果提炼**：支持使用快速模型提炼搜索结果，并在统计页单独记录工具用量。
- 📂 **工作区 Android 桥接与共享存储挂载**：支持 Android 命令桥接与设备共享存储目录挂载。
- 🧠 **增强对话历史检索与读取**：支持按范围/日期筛选、排序、消息级分页检索以及按字符区间读取历史消息。
- 📷 **长图导出优化**：优化跨屏幕密度的对话长图导出清晰度。

## 🧩 核心特性（继承自 RikkaHub）

- 🎨 Material 3 Expressive 界面与交互
- 📦 本地 PRoot / SSH / 云沙箱工作区与交互式终端
- 📱 Phone Use 无障碍操作手机
- 🎬 图片与视频媒体生成
- 🔄 多提供商接入（OpenAI、Google、Anthropic 及兼容 API）
- 🖥️ 内置 Web UI 局域网多端访问
- 🛠️ MCP、Skills、文件记忆、Prompt 模板与 SillyTavern 角色卡导入
- 📝 Markdown 渲染（代码高亮、LaTeX 公式、表格、Mermaid、HTML/SVG 预览）

## 🛠️ 本地构建

需要 JDK 17+、Android SDK 以及 Node.js / `pnpm`（用于构建 `web-ui`），无需 `google-services.json`。

```bash
# 首次构建前安装 web-ui 依赖
(cd web-ui && pnpm install --frozen-lockfile)

# 构建 Debug APK
./gradlew assembleGithubDebug

# 构建 Release APK（需在 local.properties 配置签名信息）
./gradlew assembleGithubRelease

# 运行单元测试
./gradlew test
```

Release 签名配置示例（`local.properties`）：

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## 📄 许可证与致谢

- 上游项目：[RikkaHub](https://github.com/rikkahub/rikkahub)（[https://rikka-ai.com](https://rikka-ai.com)）
- 本项目继续遵循 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0）开源。
