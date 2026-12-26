# Muse Core v0.1

Project Muse 的本地 AI 後端（Python / FastAPI），透過 WebSocket 與 **DeskMascot 2.0** 通訊。

通訊協議請見 [../docs/protocol.md](../docs/protocol.md)。

## 快速啟動（Windows + uv）

```powershell
cd D:\Mascot\muse-core
uv sync --extra dev
copy .env.example .env
```

產生一組強隨機 Token 並填入 `.env` 的 `MUSE_API_TOKEN`：

```powershell
python -c "import secrets; print(secrets.token_urlsafe(32))"
```

接著在 `.env` 填入 `GEMINI_API_KEY`（若使用 Gemini）。若之後要測本地模型，確保 Ollama 正在執行並已拉取對應模型（例如 `ollama pull qwen2.5:7b`）。

啟動伺服器（開發期綁定 `127.0.0.1:8000`）：

```powershell
uv run uvicorn muse_core.app:app --host 127.0.0.1 --port 8000 --reload
```

用 CLI 測試客戶端模擬手機連線（另開一個終端機）：

```powershell
uv run python scripts/cli_client.py --url ws://127.0.0.1:8000/ws --token <你的_MUSE_API_TOKEN>
```

切換 Ollama：在 CLI 內輸入 `/provider ollama`。

## 連線至實體手機

- **開發期**：`adb reverse tcp:8000 tcp:8000`，手機端連 `ws://127.0.0.1:8000/ws`。
- **遠端／日常使用**：把 `--host`（或 `.env` 的 `MUSE_HOST`）改成你的 Tailscale IP（例 `100.x.y.z`），**不要**公開到公網。

## 執行測試

```powershell
uv run pytest
```
