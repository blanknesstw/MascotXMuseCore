"""FastAPI application entrypoint for Muse Core."""

from __future__ import annotations

import hmac
import logging
from contextlib import asynccontextmanager

from fastapi import Depends, FastAPI, Header, HTTPException, WebSocket, WebSocketDisconnect, status
from pydantic import ValidationError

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
