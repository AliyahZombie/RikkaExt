<div align="center">
  <img src="docs/icon.png" alt="App Icon" width="100" />
  <h1>RikkaExt</h1>

An extended personal fork of [RikkaHub](https://github.com/rikkahub/rikkahub) — a native Android LLM chat client built with Jetpack Compose and Material 3 Expressive.

[简体中文](README_ZH_CN.md) | [繁體中文](README_ZH_TW.md) | English
</div>

> [!NOTE]
> **RikkaExt** is an independent fork based on [RikkaHub](https://github.com/rikkahub/rikkahub) ([rikka-ai.com](https://rikka-ai.com/)) and is not affiliated with upstream RikkaHub. Please report issues specific to RikkaExt in this repository rather than upstream.

## ✨ What's Different in RikkaExt

Built on top of upstream RikkaHub (`3.5.0`), RikkaExt includes the following additions and modifications:

- 🧹 **Clean Provider Presets**: Removes sponsored built-in chat providers, recommendation banners, and Firebase dependencies while preserving user-customized provider entries.
- 🎙️ **Audio & Video Media Inputs**: Built-in audio recording, audio/video attachments, system share-intent intake, and cross-provider multimodal encoding.
- 🖼️ **Multimodal Tool Image Results**: Web and workspace image-reading tools return images directly to vision-capable models across Google and OpenAI providers.
- 🔎 **Search Result Distillation**: Optional fast-model distillation of search results with dedicated token usage tracking.
- 📂 **Workspace Android Bridge & Shared Storage Mounts**: Supports Android command bridging and mounting shared device storage into local workspaces.
- 🧠 **Enhanced Conversation History Search & Reading**: Scoped FTS search with date filters, sorting, message-level pagination, and bounded character-range reading.
- 📷 **Improved Conversation Export**: Consistent high-density image export across screen densities.

## 🧩 Core Features (Inherited from RikkaHub)

- 🎨 Material 3 Expressive design
- 📦 Sandboxed PRoot, SSH, and cloud workspaces with terminal support
- 📱 Phone Use accessibility automation
- 🎬 Image & video generation
- 🔄 Multi-provider LLM support (OpenAI, Google, Anthropic, and compatible APIs)
- 🖥️ Embedded Web UI for multi-device access
- 🛠️ MCP, Skills, file-based memory, prompt templates, and SillyTavern character card import
- 📝 Rich Markdown rendering (code highlighting, LaTeX, tables, Mermaid, HTML/SVG preview)

## 🛠️ Build

Requirements: JDK 17+, Android SDK, Node.js & `pnpm` (for `web-ui`). No `google-services.json` is required.

```bash
# Install web-ui dependencies once
(cd web-ui && pnpm install --frozen-lockfile)

# Build Debug APK
./gradlew assembleGithubDebug

# Build Release APK (requires signing keys in local.properties)
./gradlew assembleGithubRelease

# Run unit tests
./gradlew test
```

For signed release builds, configure `local.properties`:

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

## 📄 License & Attribution

- Upstream project: [RikkaHub](https://github.com/rikkahub/rikkahub) ([https://rikka-ai.com](https://rikka-ai.com))
- Licensed under the [GNU Affero General Public License v3.0](LICENSE) (AGPL-3.0).
