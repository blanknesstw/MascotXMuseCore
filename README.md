# Project Muse — DeskMascot 2.0 × Muse Core

> Your AI, Your Data, Your Control.

Local-first、Privacy-first 的個人 AI 助理系統，由 **Muse Core**（桌機端 Python / FastAPI 後端）與 **DeskMascot 2.0**（Android 手機桌娘 Client）組成。

---

## 專案結構

- `muse-core/`：Python / FastAPI 後端，負責 AI Provider 呼叫、對話管理、工具註冊與 WebSocket / HTTP API。
- `Mascot2.0/`：Android 懸浮桌娘 App（Kotlin），負責角色互動、對話介面、系統分享接收、無障礙截圖與裝置端 OCR。
- `docs/protocol.md`：Muse Core 與 DeskMascot 之間的通訊協議說明。
- `Project_Muse_Brief_v0.2.md`：專案規劃與開發路線圖。

---

## 目前已實作功能

### 1. 桌娘互動與 AI 對話
- 懸浮視窗角色，支援點擊、長按、拖曳與自訂動作圖片（GIF / PNG / WebP / JPG）。
- 透過 WebSocket 與 Muse Core 連線，支援串流回覆、停止生成與 Client-side Tool Calling（`set_alarm`、`create_calendar_event`）。

### 2. 看內容問 AI（第一階段：系統分享）
- 支援 Android `ACTION_SEND` 接收 `text/plain` 與 `image/*`。
- 提供內容預覽、「摘要」、「翻譯成繁體中文」與自訂提問。
- 回答同時顯示在 App 內（可複製）與桌娘懸浮對話泡泡。
- **金鑰集中管理**：Gemini API 金鑰僅存放於電腦端 `muse-core/.env`，手機端不儲存任何 API Key。

### 3. 點桌娘看畫面（第二階段：截圖與 OCR 翻譯）
- 點一下桌娘出現「看畫面」與「選文字」選單（保留原本點擊互動）。
- 使用 Android 11+ `AccessibilityService.takeScreenshot()`，截圖前自動隱藏桌娘與泡泡，截完立即恢復；截圖僅暫存於記憶體，不寫入相簿。
- **看畫面**：框選裁切後送至 Muse Core 問 AI，沿用第一階段介面繼續提問。
- **選文字**：框選範圍後使用裝置端 Google ML Kit OCR（支援中、日、英文）辨識，僅將辨識出的文字送去翻譯成繁體中文，結果顯示於可捲動、可複製的桌娘對話泡泡。
- 無障礙服務僅用於按需截圖，不讀取畫面節點、不監聽輸入、不進行自動操作。

### 4. 多組 Gemini API Key 自動輪替
- 在 `muse-core/.env` 設定多組金鑰時，遇到 HTTP `429`（額度／速率上限）或 `403` 會自動切換至下一組可用金鑰。

---

## 快速開始

### 1. 啟動 Muse Core（電腦端）

```powershell
cd D:\Mascot\muse-core
uv sync --extra dev
copy .env.example .env
```

編輯 `muse-core/.env`，填入 `MUSE_API_TOKEN` 與 `GEMINI_API_KEY`（支援逗號分隔多組金鑰，或另設 `GEMINI_API_KEYS`）：

```env
MUSE_API_TOKEN=你的隨機Token
GEMINI_API_KEY=第一組Key,第二組Key
GEMINI_MODEL=gemini-3.5-flash-lite
```

啟動伺服器：

```powershell
uv run uvicorn muse_core.app:app --host 127.0.0.1 --port 8000 --reload
```

### 2. 連線到手機（USB 開發模式）

```powershell
adb reverse tcp:8000 tcp:8000
```

在手機「桌娘」App 首頁點「Muse AI 助理連線設定」，填入 `ws://127.0.0.1:8000/ws` 與 `.env` 相同的 `MUSE_API_TOKEN`。

> 若要透過區網 Wi-Fi 連線，請將 `--host` 改為 `0.0.0.0`，並將手機端網址改為電腦的區網 IP（例如 `ws://192.168.1.x:8000/ws`）。

### 3. 執行後端測試

```powershell
cd D:\Mascot\muse-core
uv run pytest
```
