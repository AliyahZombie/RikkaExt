# Repository Guidelines

## Project Overview

**RikkaExt** is a personal fork of [RikkaHub](https://github.com/rikkahub/rikkahub) — a native Android LLM chat client
built with Jetpack Compose, Kotlin, and Material 3 Expressive (MD3 Expressive).

- **Repository (`origin`)**: `https://github.com/AliyahZombie/RikkaExt`
- **Upstream Reference**: `https://github.com/rikkahub/rikkahub` (AGPL-3.0; tracked by release tag in
  `.agents/skills/upstream-sync/tracker.json`, currently `3.5.0`)
- **Branding**: User-facing app identity is `RikkaExt` (`app_name`, About page, Web UI, exported filenames/watermarks,
  default User-Agent). `SettingAboutPage` and `README*` preserve upstream `RikkaHub` attribution and links.
- **Package & Data Compatibility**: **Do NOT change** `namespace` (`me.rerere.rikkahub`) or `applicationId`
  (`me.rerere.rikkahub.aliyah`, debug suffix `.debug`). Keep existing Room database names, SharedPreferences names,
  keystore aliases, shortcut schemes, and OAuth client registrations unchanged so installed builds upgrade in place
  without data loss.

## Fork Customizations (vs. Upstream RikkaHub)

Maintain these fork-specific changes when implementing new features or merging upstream releases:

1. **Build & Distribution**:
   - Firebase (`google-services`, Analytics, Crashlytics) is removed; no `app/google-services.json` is needed.
   - `app/build.gradle.kts` restricts native ABI to `arm64-v8a` and sets `release` `optimization.enable = false`.
   - Release signing reads `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` from `local.properties`.
2. **No Sponsored Providers**:
   - Sponsored built-in chat presets, recommendation entry points, and the third-party category filter are removed.
   - `LegacyProviderPresets` drops untouched legacy sponsored presets during settings normalization while preserving
     user-customized or manually created providers.
3. **Search Result Distillation & Usage Tracking**:
   - Search tool results can be distilled via a fast model with token usage recorded in `UsageRecorder` and `StatsPage`.
4. **Multimodal Tool Image Return**:
   - Web and workspace image-reading tools return image parts directly to models across Google and OpenAI providers.
5. **Audio / Video Media Inputs & Recording**:
   - Supports in-app audio recording (`RecordingDialog`, `AudioRecording`), audio/video attachments and share intents,
     and cross-provider media request encoding (`MediaInputs`, `MediaRequest`).
6. **Workspace Android Bridge & Shared Storage Mounts**:
   - Adds Android command bridge, configurable shared storage mounts (`WorkspaceStorageMount`,
     `MANAGE_EXTERNAL_STORAGE`), Room `Migration_36_37` (unifying local and upstream v36 workspace schemas into v37),
     and improved high-density conversation image export.
7. **Enhanced Conversation History Search & Reading**:
   - Adds scoped FTS conversation search with date filters, sorting, message-level pagination, and bounded character
     range reading (`ConversationSearch`, `ConversationTools`).

## Upstream Sync Guidelines

- Keep only `origin` (`https://github.com/AliyahZombie/RikkaExt`) as the git remote in this working directory. Do
  **not** keep a default `rikkahub/rikkahub` remote here.
- Track the latest reviewed upstream release tag in `.agents/skills/upstream-sync/tracker.json`.
- Whenever upstream publishes a new release tag, execute the `upstream-sync` skill
  (`.agents/skills/upstream-sync/SKILL.md`):
  1. **Functional-Based Codebase Check**: Inspect upstream changes from the tracked tag to the latest release tag via
     GitHub API or an isolated temporary directory; group by `Fix`, `Feat`, and `Chore / Other` (keep `Chore / Other`
     in the list for user review). Report functional content and recommendations **without showing upstream commit
     hashes**, and wait for user approval.
  2. **Reference-Based Implementation**: After user approval, implement approved items natively by referencing upstream
     code—**do NOT directly `git merge` or `git cherry-pick` upstream history**.
  3. **Post-Implement**: Update `.agents/skills/upstream-sync/tracker.json` to the latest upstream release tag.
- Whenever adopting upstream changes that affect `AppDatabase` (currently v37 in RikkaExt with custom
  `WorkspaceEntity` columns), verify schema JSONs and write explicit migrations carefully.

## Design Language

The UI follows Material 3 Expressive. New and reworked screens should match it rather than the older baseline
Material 3 look (cards with dividers, plain forms).

- The app theme is `MaterialExpressiveTheme` (app/src/main/java/me/rerere/rikkahub/ui/theme/Theme.kt); prefer the
  expressive variants of components, shapes (`MaterialShapes`), emphasized typography (e.g. `titleSmallEmphasized`)
  and motion from `androidx.compose.material3` over hand-rolled equivalents.
- Settings-style and form pages use segmented groups via `CardGroup` (
  app/src/main/java/me/rerere/rikkahub/ui/components/ui/CardGroup.kt) instead of a card with dividers.
- Favor larger corner radii, filled/tonal containers, and whole-row click targets.

## Build, Test, and Development Commands

```bash
./gradlew assembleGithubDebug    # 构建 GitHub 渠道的 Debug APK（applicationId: me.rerere.rikkahub.aliyah.debug）
./gradlew assembleGithubRelease  # 构建 GitHub 渠道的 Release APK（需在 local.properties 配置签名信息）
./gradlew test                   # 运行所有模块的 JVM 单元测试
./gradlew lint                   # 运行 Android Lint
./gradlew spotlessApply          # 用 ktlint 格式化相对 origin/master 改动过的 Kotlin 文件
./gradlew spotlessCheck          # 只检查格式不改文件
```

- App 有 `distribution` 维度的 product flavor：`github`（默认）和 `play`，共用同一个 `applicationId`。
  渠道差异用 `BuildConfig.IS_PLAY_STORE` 判断（如 Play 版不检查更新、不显示更新提醒）。
- `:web:preBuild` 会执行 `web-ui` 下的 `pnpm run build` 并把产物复制到 `web/src/main/resources/static`。
- 内存受限环境构建或跑测试时，可按需传入 `-Dorg.gradle.jvmargs=-Xmx3g -Dorg.gradle.workers.max=2` 控制峰值内存。

## Module Structure

- **app**: Main application module with UI, ViewModels, and core logic
- **ai**: AI SDK abstraction layer for different providers (OpenAI, Google, Anthropic)
- **common**: Common utilities and extensions
- **document**: Document parsing module for handling PDF, DOCX, PPTX, and EPUB files
- **material3**: Material color utility extensions used by the app UI
- **mediagen**: Image and video generation adapters
- **oauth**: OAuth helpers for provider and MCP authentication
- **ui**: Reusable Compose UI components that do not depend on app logic
- **search**: Search functionality SDK for multiple providers (Exa, Tavily, Zhipu, Bing, Brave, SearXNG, and others)
- **speech**: Speech module for TTS and ASR implementations
- **web**: Embedded web server module that provides Ktor server startup function and hosts static frontend build files
  (built from `web-ui/` React project)
- **workspace**: Sandboxed per-workspace file system and shell execution environment exposed to the AI as tools.
- **terminal**: Terminal emulator core taken from termux-app's `terminal-emulator` (package `com.termux.terminal`, kept
  binary compatible with the `terminal-view` aar). `TerminalSession` runs over a `TerminalTransport`: local PRoot
  terminals use `LocalPtyTransport`, SSH and cloud sandbox workspaces use the app's `RemoteTerminalTransport`. Origin
  and local changes are listed in `terminal/README.md`.

## Concepts

- **Assistant**: An assistant configuration with system prompts, model parameters, and conversation isolation. Each
  assistant maintains its own settings including temperature, context size, custom headers, tools, memory options, regex
  transformations, and prompt injections (mode/lorebook). Assistants provide isolated chat environments with specific
  behaviors and capabilities. (`app/src/main/java/me/rerere/rikkahub/data/model/Assistant.kt`)

- **Conversation**: A persistent conversation thread between the user and an assistant. Each conversation maintains a
  list of MessageNodes in a tree structure to support message branching, along with metadata like title, creation time,
  update time, pin status, chat suggestions, optional conversation-level system prompt, and prompt injection bindings.
  Once a conversation is persisted it also holds a `ConversationConfig` snapshot (chat model, reasoning level, search,
  MCP servers, workspace, skills) taken from the assistant; from then on chat-page changes to those settings stay on
  the conversation, and code should read them through `Settings.getAssistantOf(conversation)` /
  `Settings.getChatModelOf(conversation)` instead of the assistant directly. Once loaded, the in-memory
  `ConversationSession` is the single source of truth: change a conversation through `ChatService` (which applies
  `session.update { latest -> ... }` and then `flush()`), never by saving a whole `Conversation` snapshot or one read
  back from the database; deleting also goes through `ChatService` so a running generation cannot re-insert it.
  (`app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt`,
  `app/src/main/java/me/rerere/rikkahub/data/model/ConversationConfig.kt`,
  `app/src/main/java/me/rerere/rikkahub/service/ConversationSession.kt`)

- **UIMessage**: A platform-agnostic message abstraction that encapsulates chat messages with different types of content
  parts (text, images, documents, reasoning, tool calls/results, etc.). Each message has a role (USER, ASSISTANT,
  SYSTEM, TOOL), creation timestamp, model ID, token usage information, and optional annotations. UIMessages support
  streaming updates through chunk merging. (`ai/src/main/java/me/rerere/ai/ui/Message.kt`)

- **MessageNode**: A container holding one or more UIMessages to implement message branching functionality. Each node
  maintains a list of alternative messages and tracks which message is currently selected (selectIndex). This enables
  users to regenerate responses and switch between different conversation branches, creating a tree-like conversation
  structure. (`app/src/main/java/me/rerere/rikkahub/data/model/Conversation.kt`)

- **Message Transformer**: A pipeline mechanism for transforming messages before sending to AI providers
  (`InputMessageTransformer`) or after receiving responses (`OutputMessageTransformer`). Transformers can modify
  message content, add metadata, apply templates, handle special tags, convert formats, and perform OCR. Common
  transformers include:
  - `TemplateTransformer`: Apply Pebble templates to user messages with variables like time/date
  - `ThinkTagTransformer`: Extract `<think>` tags and convert to reasoning parts
  - `RegexOutputTransformer`: Apply regex replacements to assistant responses
  - `DocumentAsPromptTransformer`: Convert document attachments to text prompts
  - `Base64ImageToLocalFileTransformer`: Convert base64 images to local file references
  - `OcrTransformer`: Perform OCR on images to extract text

  Output transformers support `visualTransform()` for UI display during streaming and `onGenerationFinish()` for final
  processing after generation completes.
  (`app/src/main/java/me/rerere/rikkahub/data/ai/transformers/Transformer.kt`)

## Internationalization

- String resources are usually located in `app/src/main/res/values*/strings.xml`; feature modules such as `search`
  may also maintain their own `values*/strings.xml`.
- Use `stringResource(R.string.key_name)` in Compose.
- Page-specific strings should use page prefix (e.g., `setting_page_`).
- If the user does not explicitly request localization, prioritize implementing functionality without considering
  localization (e.g. `Text("Hello world")`).
- Add, translate or clean up strings with the `tools/i18n` CLI (Bun); see the `i18n-localization` skill.
