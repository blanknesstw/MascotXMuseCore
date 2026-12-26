# Project Muse — Project Brief v0.1

> v0.2 說明：第 1–12 節為 v0.1 原文；第 13 節為新增內容。兩者有衝突時，以第 13 節為準。

Project Vision: Your AI, Your Data, Your Control.

## 1. Project Overview

Project Muse 是一套 Local-first、Privacy-first、Open-source 的個人 AI 助理系統。

核心目標是讓使用者能夠在自己的設備上部署、管理與使用 AI 助理，並自由選擇 AI 模型、管理個人資料，以及擴充各種工具與功能。

Muse 不會是一個由開發者集中提供、讓所有人共用的雲端 AI 服務，而是讓每位使用者都能自行部署獨立實例。

Core Principles

- Local-first： 優先考慮本地運行與資料儲存。
- Privacy-first： 使用者掌握自己的資料與 API Key。
- Open-source： 開放原始碼，允許其他開發者自行部署與擴充。
- Modular Architecture： 各模組保持獨立，降低耦合。
- User Control： 模型、權限、工具與自動化行為由使用者控制。

---

## 2. System Architecture

系統分成兩個主要部分：

### A. Muse Core — AI Backend

負責整個 AI 系統的核心運作。

預計包含：

- AI Provider Management
- Model Adapter
- Conversation Management
- Memory System
- RAG Knowledge Base
- Agent Runtime
- MCP Integration
- Task Planning
- Permission Management
- Game Automation Module

Muse Core 預計使用 Python 與 FastAPI 建構，並透過 API 與 Android Client 溝通。

### B. DeskMascot 2.0 — Android Client

GitHub Repository：

https://github.com/blanknesstw/Mascot2.0

以現有 DeskMascot 2.0 為基礎進行擴充。

目前已有的功能包含：

- Android 懸浮角色。
- 角色點擊、長按與拖曳互動。
- 自訂角色圖片。
- GIF、PNG、WebP、JPG 支援。
- 隨機閒置動作。
- 角色大小調整。

未來預計負責：

- AI 助理角色顯示。
- 對話 UI。
- 角色表情與動畫。
- AI 狀態顯示。
- 通知與互動。
- 接收 Muse Core 的回應與任務狀態。

設計原則： DeskMascot 負責呈現與互動，Muse Core 負責 AI 推論與任務處理。兩者保持獨立，未來也能讓其他開發者自行建立不同的 Client。

---

## 3. AI Provider System

第一版採用手動選擇 AI Provider，暫時不實作自動模型路由。

預計支援：

1. Local LLM（例如 Ollama）
2. OpenAI API
3. Anthropic Claude API
4. Google Gemini API

透過 Model Adapter 統一不同 Provider 的介面，盡可能提供一致的：

- Request / Response
- Streaming
- Tool Calling
- Error Handling
- Token Usage

需要注意，各家模型的 Tool Calling、上下文長度與功能可能不同，Adapter 必須保留各 Provider 的能力差異。

API Key 必須儲存在 Muse Core 的安全環境中，不得直接寫入 Android APK 或公開 Git Repository。

---

## 4. Memory & Knowledge System

未來規劃建立多層次記憶系統：

### Conversation Memory

保存對話上下文，讓助理能夠延續對話。

### Long-term Memory

保存使用者允許保存的重要資訊，支援查詢與管理。

### RAG Knowledge Base

讓使用者匯入文件、筆記與其他知識資料，提供檢索增強生成能力。

### Knowledge Graph

未來可加入知識圖譜，建立不同記憶與知識之間的關係。

此模組不應在 MVP 階段一次完成，應先確立資料結構與介面。

---

## 5. Agent & MCP System

Muse 未來希望支援 Agent 與 MCP，讓 AI 不只回答問題，也能在使用者授權下使用工具。

預計功能：

- Tool Calling
- MCP Client / Server
- Task Planning
- Task Execution
- Task Status Tracking
- Permission Management

Security Requirements

- MCP Tool 採白名單。
- 採用最小權限原則。
- 限制檔案系統與系統操作權限。
- 敏感操作必須取得使用者確認。
- 具備停止與取消任務的能力。
- 對外部內容與 Prompt Injection 保持防護。

Agent 不應擁有不受限制的系統存取權限。

---

## 6. Game Automation Module

### 第一階段目標

以《碧藍航線》（Azur Lane）作為第一個實際應用場景，研究 Muse 如何透過視覺辨識與授權的 UI 操作完成有限的遊戲流程。

### Hardware Configuration

Android Device：

- ASUS ROG Phone 9 Pro
- 使用實體 Android 手機執行遊戲。
- 負責畫面擷取與操作。

Desktop Server：

- Windows Environment
- 負責 Muse Core。
- 負責 AI 推論、任務規劃與遊戲狀態管理。

第一階段不以 Android Emulator 作為主要執行環境。

### Game Automation Architecture

#### 1. Game Perception

負責理解手機目前顯示的畫面。

預計使用：

- Computer Vision
- OCR
- UI Element Detection
- Image Recognition

優先使用傳統 CV 與 OCR 處理固定遊戲介面，避免每次畫面辨識都依賴大型 AI 模型。

#### 2. Game State Management

將辨識結果轉換成結構化的遊戲狀態。

例如：

- Main Menu
- Battle
- Battle Result
- Formation
- Mission
- Unknown State

系統必須能夠判斷目前處於哪個狀態，以及辨識結果是否足夠可靠。

#### 3. AI Decision Making

由 AI 負責較高層次的判斷與決策。

例如：

- 根據目前狀態判斷下一步。
- 根據任務目標規劃操作流程。
- 遇到不確定狀況時決定是否暫停。
- 根據執行結果調整後續計畫。

不需要將每個畫面或每次操作都送往 GPT、Claude 等大型模型。

#### 4. Action Executor

負責將決策轉換成手機端的操作。

需要具備：

- 操作授權。
- 執行結果回報。
- 操作結果驗證。
- 暫停與停止機制。

Important Constraints

- 不竄改遊戲記憶體或封包。
- 不繞過遊戲安全機制。
- 實作前確認遊戲服務條款與相關政策。
- 不確定操作是否正確時，應停止並詢問使用者。
- 先驗證 Android 端的畫面擷取與 UI 操作可行性。

---

## 7. Network Architecture

Muse 預設只在本機或私人網路環境中提供服務。

### Local Access

- Muse Core 預設綁定 localhost。
- Android Client 與 Muse Core 透過安全 API 溝通。
- 不公開不必要的服務 Port。

### Remote Access

未來考慮使用：

- Tailscale
- WireGuard

讓使用者能在外部網路透過私人 VPN 存取家中的 Muse Core。

第一版不需要公開部署給其他使用者使用，也不需要將自己的桌機當成其他人的 AI Server。

---

## 8. Security & Privacy

安全性是 Muse 的核心設計要求。

預計採用：

- API Authentication
- API Key Secure Storage
- Local Data Isolation
- MCP Tool Allowlist
- Least Privilege
- Human-in-the-loop Approval
- Prompt Injection Protection
- File System Access Control
- Task Cancellation
- Data Export & Backup

所有使用者應能自行管理自己的資料、模型設定與權限。

---

## 9. Development Environment

Desktop

- CPU：AMD Ryzen 7 7700
- GPU：NVIDIA RTX 5060 Ti 16GB
- RAM：32GB
- OS：Windows

Android

- Device：ASUS ROG Phone 9 Pro
- RAM：16GB
- Development：Kotlin / Android

Proposed Technology Stack

| Component | Technology |
|---|---|
| Android Client | Kotlin |
| Backend | Python |
| API Framework | FastAPI |
| Real-time Communication | WebSocket |
| Local LLM | Ollama |
| Vector Database | 待評估 |
| Knowledge Graph | 待評估 |
| Deployment | Docker Compose（待驗證 Windows 環境相容性） |

技術選型仍可依實際測試結果調整。

---

## 10. Development Roadmap

### Phase 0 — Repository & Feasibility Assessment

- 完整檢查 DeskMascot 2.0 原始碼。
- 了解現有 Android 架構。
- 評估 Android 與 Muse Core 的通訊方式。
- 確認 ROG Phone 9 Pro 的畫面擷取與操作可行性。
- 確認遊戲條款與技術限制。
- 建立系統架構圖。

### Phase 1 — Muse Core MVP

- 建立 FastAPI Backend。
- 建立 Model Adapter。
- 支援至少一個 AI Provider。
- 建立基本對話 API。
- 實作 Streaming。
- 建立基本身分驗證。

### Phase 2 — DeskMascot Integration

- 串接 Muse Core。
- 建立對話介面。
- 顯示 AI 回應。
- 顯示模型與連線狀態。
- 保留現有角色功能。

### Phase 3 — Game Perception Prototype

- 實體手機畫面擷取。
- CV / OCR 測試。
- 遊戲 UI 狀態辨識。
- 建立 Game State Manager。
- 驗證辨識結果的可靠性。

### Phase 4 — Game Automation Prototype

- 建立有限任務流程。
- 實作 AI Decision Making。
- 建立 Action Executor。
- 加入操作驗證與停止機制。
- 進行實機測試。

### Phase 5 — Memory & Agent Expansion

- Conversation Memory。
- Long-term Memory。
- RAG。
- MCP。
- Task Management。
- Permission Management。

### Phase 6 — Open-source Release

- 整理專案結構。
- 建立 Docker Compose 部署流程。
- 提供 ".env.example"。
- 撰寫 README 與部署文件。
- 加入安全性說明。
- 選擇適合的 Open-source License。

---

## 11. Open-source Philosophy

Muse 的目標不是讓所有人使用同一個雲端助理，而是讓每個人都能擁有自己的 Muse。

每個使用者應能：

- 自行部署 Muse Core。
- 使用自己的 AI Provider。
- 使用自己的 API Key。
- 管理自己的資料。
- 自行決定開放哪些工具與權限。
- 建立自己的角色 Client。
- 自行擴充功能。

Project Muse 的核心理念：

«Your AI, Your Data, Your Control.»

---

## 12. Current Priorities

目前最重要的工作不是立即實作所有功能，而是：

1. 盤點 DeskMascot 2.0 現有程式碼。
2. 確立 Muse Core 與 Android Client 的 API 邊界。
3. 驗證實體手機畫面擷取與操作的技術可行性。
4. 建立可運作的 Muse Core MVP。
5. 以模組化方式逐步擴充。

Development Principle：先建立穩定、可測試的核心，再逐步增加能力。

---

## 13. v0.2 增補

### 13.1 定位

Muse 首先是「手機上的 AI 助理」，同時保留自動玩遊戲的功能。

### 13.2 分工：桌機是腦，手機是眼和手

- 手機：畫面擷取、點擊與滑動、緊急停止。
- 桌機：畫面辨識、狀態判斷、決定下一步。
- 迴圈：截圖 → 傳桌機 → 回傳動作 → 手機執行 → 再截圖確認。

### 13.3 實作路線

1. 原型：用 ADB（無線偵錯）截圖與操作，手機端不用寫 App。
2. 之後：整合進 DeskMascot，用 AccessibilityService 的 `dispatchGesture` 點擊、MediaProjection 截圖。

桌機決策層只依賴 `screenshot()`、`tap()`、`swipe()` 介面，方便替換底層實作。

### 13.4 設計規則

- 固定流程用 CV 與模板比對，認不出畫面才呼叫 LLM。
- 每個動作附上依據的截圖編號，畫面已改變就丟棄。
- 斷線或連續認不出畫面時停手。
- 自動化期間隱藏懸浮角色，避免入鏡或擋住點擊。

### 13.5 助理 v0.1 範圍

- 點懸浮角色開啟對話，串流回覆。
- 透過 Tailscale 連回桌機，離線時角色明確顯示。
- 兩三個手機工具：鬧鐘／提醒、行事曆、處理分享的文字或截圖。
- 簡單對話紀錄；長期記憶與 RAG 延後。
- API 支援：Core 發出 tool call → App 執行（必要時先確認）→ 回傳結果。
- WebSocket 訊息類型：使用者訊息、串流片段、tool call、tool result、錯誤、取消。

### 13.6 網路修正

localhost 只適用本機；手機連線時改綁 Tailscale 介面並強制驗證。開發期可用 `adb reverse`。

### 13.7 第一個里程碑

遊戲：桌機認出主畫面，點進一個選單，並確認確實進入。

### 13.8 已知限制與可參考專案

- 遊戲在實體手機上跑時，手機無法同時正常使用。
- 自動化可能違反遊戲條款並導致封號，實作前須閱讀台服條款。
- AzurLaneAutoScript（Alas）是現成的碧藍航線自動化專案，可參考或整合；台服部分功能可能不可用。
