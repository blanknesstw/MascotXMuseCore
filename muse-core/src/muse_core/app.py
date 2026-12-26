"""FastAPI application entrypoint for Muse Core."""

from __future__ import annotations

import hmac
import logging
from contextlib import asynccontextmanager

import httpx
from fastapi import Depends, FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect, status
from pydantic import BaseModel, ValidationError

from muse_core.config import Settings, get_settings
from muse_core.core.session import MuseSession
from muse_core.protocol import (
    PROTOCOL_VERSION,
    CancelMessage,
    ErrorMessage,
    PingMessage,
    PongMessage,
    StatusMessage,
    ToolResultMessage,
    UserMessage,
    parse_client_message,
)
from muse_core.providers.registry import ProviderRegistry, create_default_provider_registry
from muse_core.storage.sqlite import SQLiteConversationStore
from muse_core.tools.builtins import create_default_tool_registry
from muse_core.tools.registry import ToolRegistry

logger = logging.getLogger(__name__)


def _verify_token(provided: str | None, expected: str) -> bool:
    if not expected:
        return False
    if not provided:
        return False
    return hmac.compare_digest(provided, expected)


def _extract_bearer(authorization: str | None) -> str | None:
    if not authorization:
        return None
    parts = authorization.split(" ", 1)
    if len(parts) == 2 and parts[0].lower() == "bearer":
        return parts[1].strip()
    return None


class AskRequest(BaseModel):
    prompt: str
    image_base64: str | None = None
    image_mime_type: str | None = None
    model: str | None = None


def create_app(
    *,
    settings: Settings | None = None,
    providers: ProviderRegistry | None = None,
    tools: ToolRegistry | None = None,
    store: SQLiteConversationStore | None = None,
) -> FastAPI:
    cfg = settings or get_settings()
    provider_registry = providers or create_default_provider_registry(cfg)
    tool_registry = tools or create_default_tool_registry()
    conv_store = store or SQLiteConversationStore(cfg.db_path)

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        if not cfg.muse_api_token:
            logger.warning(
                "MUSE_API_TOKEN is empty. Protected endpoints will reject all requests "
                "until you set a strong token in .env."
            )
        elif cfg.muse_api_token == "change-me-to-a-strong-random-token":
            logger.warning(
                "MUSE_API_TOKEN is still using the example placeholder. "
                "Replace it with a random token before connecting from a phone."
            )
        yield
        if store is None:
            conv_store.close()

    app = FastAPI(title="Muse Core", version="0.1.0", lifespan=lifespan)

    def require_auth(authorization: str | None = Header(default=None)) -> None:
        token = _extract_bearer(authorization)
        if not _verify_token(token, cfg.muse_api_token):
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid or missing Bearer token",
            )

    @app.get("/health")
    async def health() -> dict:
        return {
            "status": "ok",
            "protocol_version": PROTOCOL_VERSION,
            "default_provider": provider_registry.default_provider,
        }

    @app.get("/providers", dependencies=[Depends(require_auth)])
    async def list_providers() -> dict:
        return {
            "default_provider": provider_registry.default_provider,
            "providers": provider_registry.list_info(),
        }

    @app.get("/tools", dependencies=[Depends(require_auth)])
    async def list_tools() -> dict:
        return {
            "tools": [
                {
                    "name": t.name,
                    "target": t.target,
                    "requires_confirmation": t.requires_confirmation,
                    "description": t.description,
                }
                for t in tool_registry.list_tools()
            ]
        }

    @app.get("/conversations", dependencies=[Depends(require_auth)])
    async def list_conversations() -> dict:
        return {"conversations": conv_store.list_conversations()}

    @app.get("/conversations/{conversation_id}/messages", dependencies=[Depends(require_auth)])
    async def get_conversation_messages(conversation_id: str) -> dict:
        return {
            "conversation_id": conversation_id,
            "messages": conv_store.get_messages(conversation_id),
        }

    @app.delete("/conversations/{conversation_id}", dependencies=[Depends(require_auth)])
    async def delete_conversation(conversation_id: str) -> dict:
        deleted = conv_store.delete_conversation(conversation_id)
        if not deleted:
            raise HTTPException(status_code=404, detail="Conversation not found")
        return {"deleted": True, "conversation_id": conversation_id}

    ask_key_index = 0

    @app.post("/ask", dependencies=[Depends(require_auth)])
    async def ask_gemini(req: AskRequest) -> dict:
        nonlocal ask_key_index
        keys = cfg.gemini_api_keys_list()
        if not keys:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Muse Core 的 .env 尚未設定 GEMINI_API_KEY",
            )
        prompt = req.prompt.strip()
        if not prompt:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="提問內容不可為空",
            )

        model = (req.model or "").strip() or cfg.gemini_model
        parts: list[dict] = [{"text": prompt}]
        if req.image_base64:
            parts.append({
                "inlineData": {
                    "mimeType": req.image_mime_type or "image/jpeg",
                    "data": req.image_base64,
                }
            })

        url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
        resp = None
        try:
            async with httpx.AsyncClient(timeout=60.0) as client:
                for attempt in range(len(keys)):
                    idx = (ask_key_index + attempt) % len(keys)
                    resp = await client.post(
                        url,
                        params={"key": keys[idx]},
                        json={"contents": [{"parts": parts}]},
                    )
                    if resp.status_code in (429, 403) and attempt + 1 < len(keys):
                        logger.warning("Gemini API key #%d hit HTTP %d, rotating to next key", idx + 1, resp.status_code)
                        ask_key_index = (idx + 1) % len(keys)
                        continue
                    ask_key_index = idx
                    break
        except httpx.RequestError as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"無法連線至 Gemini API：{exc}",
            ) from exc

        assert resp is not None

        if resp.status_code >= 400:
            err_msg = ""
            try:
                err_msg = resp.json().get("error", {}).get("message", "")
            except Exception:
                err_msg = resp.text[:300]
            raise HTTPException(
                status_code=resp.status_code,
                detail=err_msg or f"Gemini API 錯誤（HTTP {resp.status_code}）",
            )

        data = resp.json()
        candidates = data.get("candidates") or []
        texts: list[str] = []
        if candidates:
            content_parts = (candidates[0].get("content") or {}).get("parts") or []
            for p in content_parts:
                t = p.get("text")
                if t:
                    texts.append(t)
        answer = "\n".join(texts).strip()
        if not answer:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail="AI 沒有回傳內容，請稍後再試",
            )
        return {"text": answer, "model": model}

    @app.websocket("/ws")
    async def websocket_endpoint(ws: WebSocket) -> None:
        header_token = _extract_bearer(ws.headers.get("authorization"))
        query_token = ws.query_params.get("token")
        token = header_token or query_token

        if not _verify_token(token, cfg.muse_api_token):
            await ws.close(code=4401, reason="Unauthorized")
            return

        await ws.accept()
        session = MuseSession(
            settings=cfg,
            providers=provider_registry,
            tools=tool_registry,
            store=conv_store,
            send=ws.send_json,
        )

        default_adapter = None
        try:
            default_adapter = provider_registry.get(cfg.default_provider)
        except Exception:
            pass

        await session.emit(
            StatusMessage(
                state="idle",
                provider=default_adapter.name if default_adapter else cfg.default_provider,
                model=default_adapter.default_model if default_adapter else None,
                detail="connected",
            ).model_dump()
        )

        try:
            while True:
                raw = await ws.receive_json()
                if not isinstance(raw, dict):
                    await session.emit(
                        ErrorMessage(
                            code="invalid_message",
                            message="Expected JSON object",
                        ).model_dump()
                    )
                    continue

                try:
                    msg = parse_client_message(raw)
                except (ValueError, ValidationError) as exc:
                    await session.emit(
                        ErrorMessage(
                            conversation_id=raw.get("conversation_id"),
                            turn_id=raw.get("turn_id"),
                            code="invalid_message",
                            message=str(exc),
                        ).model_dump()
                    )
                    continue

                if isinstance(msg, PingMessage):
                    await session.emit(PongMessage().model_dump())
                elif isinstance(msg, UserMessage):
                    await session.handle_user_message(msg)
                elif isinstance(msg, ToolResultMessage):
                    await session.handle_tool_result(msg)
                elif isinstance(msg, CancelMessage):
                    await session.handle_cancel(msg)
        except WebSocketDisconnect:
            pass
        finally:
            await session.close()

    return app


app = create_app()
