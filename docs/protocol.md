# Project Muse WebSocket & HTTP Protocol (v1)

`protocol_version`: `1`

這份文件是 **Muse Core**（桌機後端）與 **DeskMascot 2.0**（Android Client，或任何第三方 Client）之間唯一的通訊契約。

## 1. 網路與驗證

- 開發期：Core 綁定 `127.0.0.1:8000`，Android 透過 `adb reverse tcp:8000 tcp:8000` 連線。
- 遠端／日常使用：Core 綁定 Tailscale 介面（`100.x.y.z:8000`），**不公開至公網**。
- 所有受保護端點皆需 Bearer Token（由 `.env` 的 `MUSE_API_TOKEN` 設定，**不得**寫死在 APK 或 Git）：
  - HTTP：`Authorization: Bearer <token>`
  - WebSocket：優先使用 Header `Authorization: Bearer <token>`；若 Client 庫限制無法帶 Header，可改以查詢參數 `?token=<token>`。

## 2. HTTP Endpoints

| Method | Path | Auth | 說明 |
|---|---|---|---|
| `GET` | `/health` | No | 回傳 `{"status": "ok", "protocol_version": 1, "default_provider": "..."}` |
| `GET` | `/providers` | Yes | 列出已設定的 AI Provider、目前預設模型與能力旗標 |
| `GET` | `/conversations` | Yes | 列出最近的對話摘要 |
| `GET` | `/conversations/{id}/messages` | Yes | 取得指定對話的歷史訊息 |
| `DELETE` | `/conversations/{id}` | Yes | 刪除指定對話 |

## 3. WebSocket `/ws`

連線成功後，Core 會先發送一則 `status` 訊息告知可用 provider 與預設 provider。

所有訊息都是 JSON 物件，共用基本欄位：

```json
{
  "type": "<message_type>",
  "protocol_version": 1,
  "conversation_id": "conv_...",
  "turn_id": "turn_..."
}
```

### 3.1 Client → Core

#### `user_message`
發送使用者訊息，觸發一輪 AI 回覆（可選指定 `provider` 與 `model`，未指定時使用 Core 預設值）。

```json
{
  "type": "user_message",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "text": "幫我設明天早上七點的鬧鐘",
  "provider": "gemini",
  "model": null,
  "client_tools": null
}
```

- `conversation_id`：可省略，省略時由 Core 自動建立或使用 `"default"`。
- `client_tools`：可選，覆寫該連線支援的 Client 工具名稱白名單（未傳則使用 Core 預設白名單）。

#### `tool_result`
回應 Core 先前發出的 `tool_call`（`target: "client"`）。

```json
{
  "type": "tool_result",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "call_id": "call_abc",
  "ok": true,
  "result": { "scheduled": true, "time": "07:00" },
  "error": null
}
```

#### `cancel`
取消目前正在進行的 turn（中止 LLM 串流與等待中的 tool call）。

```json
{
  "type": "cancel",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001"
}
```

#### `ping`
心跳檢查。

```json
{ "type": "ping", "protocol_version": 1 }
```

### 3.2 Core → Client

#### `status`
連線或 turn 狀態更新（供角色切換表情／狀態指示）。

```json
{
  "type": "status",
  "protocol_version": 1,
  "state": "idle",
  "conversation_id": null,
  "turn_id": null,
  "provider": "gemini",
  "model": "gemini-2.5-flash",
  "detail": "connected"
}
```

`state` 常見值：`idle` | `thinking` | `streaming` | `waiting_tool` | `cancelled`

#### `assistant_delta`
模型串流輸出的文字片段。

```json
{
  "type": "assistant_delta",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "delta": "好的，"
}
```

#### `tool_call`
當模型決定呼叫 **Client 端工具**（例如鬧鐘、行事曆、分享截圖）時，Core 送出此訊息並等待相同 `call_id` 的 `tool_result`。

```json
{
  "type": "tool_call",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "call_id": "call_abc",
  "name": "set_alarm",
  "arguments": { "hour": 7, "minute": 0, "label": "起床" },
  "requires_confirmation": true,
  "description": "在手機上設定鬧鐘"
}
```

- `requires_confirmation: true` 時，Client **必須**先取得使用者確認，才可執行並回傳 `tool_result`；使用者拒絕時回傳 `ok: false, error: "user_denied"`。
- 若超過逾時（預設 60 秒）未收到 `tool_result`，Core 會將結果視為逾時錯誤並通知模型。

#### `assistant_done`
本輪回覆結束。

```json
{
  "type": "assistant_done",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "provider": "gemini",
  "model": "gemini-2.5-flash",
  "text": "好的，已幫你設定明天早上七點的鬧鐘。",
  "usage": { "input_tokens": 120, "output_tokens": 24, "total_tokens": 144 },
  "cancelled": false
}
```

#### `error`
發生錯誤時回報。

```json
{
  "type": "error",
  "protocol_version": 1,
  "conversation_id": "default",
  "turn_id": "turn_001",
  "code": "provider_error",
  "message": "Gemini API returned HTTP 401"
}
```

常見 `code`：`auth_failed` | `invalid_message` | `unknown_provider` | `provider_not_configured` | `provider_error` | `tool_timeout` | `turn_busy` | `internal_error`

#### `pong`
回應 `ping`。

```json
{ "type": "pong", "protocol_version": 1 }
```

## 4. 工具分流規則（Tool Routing）

每個工具在 Muse Core 的 Tool Registry 內明確標記 `target`：

- `server`：在桌機端直接執行（例：`get_current_time`，以及未來的 MCP / 遊戲自動化指令）。
- `client`：透過 WebSocket `tool_call` 下發給手機執行（例：`set_alarm`、`create_reminder`、`create_calendar_event`）。

AI 模型看到的是一致的 function calling schema，不需要知道工具在哪一台設備上執行。

## 5. 內建 Client Tool 建議 Schema（v0.1）

| 名稱 | 參數 | `requires_confirmation` |
|---|---|---|
| `set_alarm` | `hour: int (0-23)`, `minute: int (0-59)`, `label?: string` | `true` |
| `create_reminder` | `title: string`, `iso_time?: string`, `notes?: string` | `true` |
| `create_calendar_event` | `title: string`, `start_iso: string`, `end_iso?: string`, `notes?: string` | `true` |
