<div align="center">
  <img src="docs/icon.png" alt="App 圖標" width="100" />
  <h1>RikkaExt</h1>

基於 [RikkaHub](https://github.com/rikkahub/rikkahub) 擴展維護的自用原生 Android LLM 聊天客戶端，採用 Jetpack Compose 與 Material 3 Expressive 設計。

[English](README.md) | 繁體中文 | [简体中文](README_ZH_CN.md)
</div>

> [!NOTE]
> **RikkaExt** 是基於上游專案 [RikkaHub](https://github.com/rikkahub/rikkahub)（[rikka-ai.com](https://rikka-ai.com/)）的獨立分支，與上游官方無關。與本分支相關的問題請在本儲存庫回報。

## ✨ RikkaExt 擴展與改動

基於上游 RikkaHub `3.5.0`，RikkaExt 包含以下新增與調整：

- 🧹 **精簡預設與依賴**：移除內建贊助商供應商、推薦入口與 Firebase 依賴，升級時保留使用者自訂設定。
- 🎙️ **音視訊輸入與錄音**：支援應用內錄音、音視訊附件與系統分享接入，跨供應商統一編碼傳遞。
- 🖼️ **工具回傳圖片**：支援透過網路與工作區圖片工具將圖片直接傳遞給模型。
- 🔎 **搜尋結果提煉**：支援使用快速模型提煉搜尋結果並記錄工具用量。
- 📂 **工作區 Android 橋接與共享儲存掛載**：支援 Android 命令橋接與共享儲存目錄掛載。
- 🧠 **增強對話歷史檢索與讀取**：支援範圍/日期篩選、排序、訊息分頁檢索與區間讀取。
- 📷 **長圖匯出最佳化**：最佳化跨螢幕密度的對話長圖匯出效果。

## 🛠️ 本地建置

需要 JDK 17+、Android SDK 以及 Node.js / `pnpm`，無需 `google-services.json`。

```bash
(cd web-ui && pnpm install --frozen-lockfile)
./gradlew assembleGithubDebug
./gradlew assembleGithubRelease
./gradlew test
```

## 📄 授權條款與致謝

- 上游專案：[RikkaHub](https://github.com/rikkahub/rikkahub)（[https://rikka-ai.com](https://rikka-ai.com)）
- 基於 [GNU Affero General Public License v3.0](LICENSE)（AGPL-3.0）開源。
