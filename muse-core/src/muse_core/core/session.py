"""Per-connection WebSocket session and turn orchestration."""

from __future__ import annotations

import asyncio
import json
import logging
from collections.abc import Awaitable, Callable
from typing import Any

from muse_core.config import Settings
from muse_core.protocol import (
    AssistantDeltaMessage,
    AssistantDoneMessage,
    CancelMessage,
    ErrorMessage,
    StatusMessage,
    ToolCallMessage,
    ToolResultMessage,
    UsageInfo,
    UserMessage,
)
from muse_core.providers.base import ChatMessage, NormalizedToolCall, ProviderError
from muse_core.providers.registry import ProviderRegistry
from muse_core.storage.sqlite import SQLiteConversationStore
from muse_core.tools.registry import ToolRegistry

logger = logging.getLogger(__name__)

SendFn = Callable[[dict[str, Any]], Awaitable[None]]


class MuseSession:
    """Handles one connected client's turns, tool roundtrips, and cancellations."""

    def __init__(
        self,
        *,
        settings: Settings,
        providers: ProviderRegistry,
        tools: ToolRegistry,
        store: SQLiteConversationStore,
        send: SendFn,
    ) -> None:
        self._settings = settings
        self._providers = providers
        self._tools = tools
        self._store = store
        self._send = send
        self._send_lock = asyncio.Lock()

        self._active_task: asyncio.Task[None] | None = None
        self._active_turn_id: str | None = None
        self._pending_tool_calls: dict[str, asyncio.Future[ToolResultMessage]] = {}

    async def emit(self, payload: dict[str, Any]) -> None:
        async with self._send_lock:
            await self._send(payload)

    async def handle_user_message(self, msg: UserMessage) -> None:
        if self._active_task and not self._active_task.done():
            await self.emit(
                ErrorMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    code="turn_busy",
                    message="Another turn is already running. Cancel it first.",
                ).model_dump()
            )
            return

        self._active_turn_id = msg.turn_id
        self._active_task = asyncio.create_task(self._run_turn(msg))

    async def handle_tool_result(self, msg: ToolResultMessage) -> None:
        fut = self._pending_tool_calls.get(msg.call_id)
        if fut is not None and not fut.done():
            fut.set_result(msg)

    async def handle_cancel(self, msg: CancelMessage) -> None:
        if self._active_task and not self._active_task.done():
            if not msg.turn_id or msg.turn_id == self._active_turn_id:
                self._active_task.cancel()

    async def close(self) -> None:
        if self._active_task and not self._active_task.done():
            self._active_task.cancel()
            try:
                await self._active_task
            except asyncio.CancelledError:
                pass
        for fut in self._pending_tool_calls.values():
            if not fut.done():
                fut.cancel()
        self._pending_tool_calls.clear()

    def _load_history(self, conversation_id: str) -> list[ChatMessage]:
        messages: list[ChatMessage] = []
        if self._settings.system_prompt:
            messages.append(ChatMessage(role="system", content=self._settings.system_prompt))

        for row in self._store.get_messages(conversation_id, limit=60):
            role = row["role"]
            if role in ("user", "system"):
                messages.append(ChatMessage(role=role, content=row["content"]))
            elif role == "assistant":
                tcs = [
                    NormalizedToolCall(
                        call_id=tc["call_id"],
                        name=tc["name"],
                        arguments=tc.get("arguments") or {},
                        raw_metadata=tc.get("raw_metadata") or {},
                    )
                    for tc in (row["tool_calls"] or [])
                ]
                messages.append(
                    ChatMessage(role="assistant", content=row["content"], tool_calls=tcs)
                )
            elif role == "tool":
                messages.append(
                    ChatMessage(
                        role="tool",
                        content=row["content"],
                        tool_call_id=row["tool_call_id"],
                        tool_name=row["tool_name"],
                    )
                )
        return messages

    async def _run_turn(self, msg: UserMessage) -> None:
        provider_name = msg.provider or self._settings.default_provider
        model_name = msg.model or ""
        total_usage = UsageInfo()
        accumulated_text = ""

        try:
            adapter = self._providers.get(provider_name)
            provider_name = adapter.name
            model_name = msg.model or adapter.default_model

            if not adapter.is_configured():
                raise ProviderError(
                    f"Provider {provider_name!r} is not configured.",
                    code="provider_not_configured",
                )

            self._store.append_message(msg.conversation_id, "user", msg.text)
            history = self._load_history(msg.conversation_id)

            active_tools = self._tools.list_tools(client_allowlist=msg.client_tools)
            tool_schemas = [t.to_schema() for t in active_tools] if active_tools else None

            await self.emit(
                StatusMessage(
                    state="thinking",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                ).model_dump()
            )

            for _round in range(self._settings.max_tool_rounds):
                round_text_parts: list[str] = []
                round_tool_calls: list[NormalizedToolCall] = []
                sent_streaming_status = False

                async for event in adapter.stream_chat(
                    history,
                    model=model_name,
                    tools=tool_schemas,
                ):
                    if event.kind == "text_delta" and event.text:
                        if not sent_streaming_status:
                            sent_streaming_status = True
                            await self.emit(
                                StatusMessage(
                                    state="streaming",
                                    conversation_id=msg.conversation_id,
                                    turn_id=msg.turn_id,
                                    provider=provider_name,
                                    model=model_name,
                                ).model_dump()
                            )
                        round_text_parts.append(event.text)
                        accumulated_text += event.text
                        await self.emit(
                            AssistantDeltaMessage(
                                conversation_id=msg.conversation_id,
                                turn_id=msg.turn_id,
                                delta=event.text,
                            ).model_dump()
                        )
                    elif event.kind == "tool_call" and event.tool_call is not None:
                        round_tool_calls.append(event.tool_call)
                    elif event.kind == "usage" and event.usage is not None:
                        total_usage = UsageInfo(
                            input_tokens=(total_usage.input_tokens or 0)
                            + (event.usage.input_tokens or 0),
                            output_tokens=(total_usage.output_tokens or 0)
                            + (event.usage.output_tokens or 0),
                            total_tokens=(total_usage.total_tokens or 0)
                            + (event.usage.total_tokens or 0),
                        )

                round_text = "".join(round_text_parts)
                self._store.append_message(
                    msg.conversation_id,
                    "assistant",
                    round_text,
                    tool_calls=[tc.to_dict() for tc in round_tool_calls] or None,
                    provider=provider_name,
                    model=model_name,
                )
                history.append(
                    ChatMessage(
                        role="assistant",
                        content=round_text,
                        tool_calls=round_tool_calls,
                    )
                )

                if not round_tool_calls:
                    break

                # Route each tool call to server or client
                for tc in round_tool_calls:
                    tool_result_payload = await self._dispatch_tool_call(
                        msg, tc, provider_name, model_name
                    )
                    serialized = json.dumps(tool_result_payload, ensure_ascii=False)
                    self._store.append_message(
                        msg.conversation_id,
                        "tool",
                        serialized,
                        tool_call_id=tc.call_id,
                        tool_name=tc.name,
                    )
                    history.append(
                        ChatMessage(
                            role="tool",
                            content=serialized,
                            tool_call_id=tc.call_id,
                            tool_name=tc.name,
                        )
                    )

                await self.emit(
                    StatusMessage(
                        state="thinking",
                        conversation_id=msg.conversation_id,
                        turn_id=msg.turn_id,
                        provider=provider_name,
                        model=model_name,
                        detail="processing_tool_results",
                    ).model_dump()
                )

            await self.emit(
                AssistantDoneMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                    text=accumulated_text,
                    usage=total_usage,
                    cancelled=False,
                ).model_dump()
            )
            await self.emit(
                StatusMessage(
                    state="idle",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                ).model_dump()
            )
        except asyncio.CancelledError:
            await self.emit(
                AssistantDoneMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                    text=accumulated_text,
                    usage=total_usage,
                    cancelled=True,
                ).model_dump()
            )
            await self.emit(
                StatusMessage(
                    state="cancelled",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                ).model_dump()
            )
            raise
        except ProviderError as exc:
            await self.emit(
                ErrorMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    code=exc.code,
                    message=str(exc),
                ).model_dump()
            )
            await self.emit(
                StatusMessage(
                    state="idle",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                ).model_dump()
            )
        except Exception as exc:
            logger.exception("Unhandled error during turn %s", msg.turn_id)
            await self.emit(
                ErrorMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    code="internal_error",
                    message=str(exc),
                ).model_dump()
            )
            await self.emit(
                StatusMessage(
                    state="idle",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                ).model_dump()
            )
        finally:
            if self._active_turn_id == msg.turn_id:
                self._active_turn_id = None

    async def _dispatch_tool_call(
        self,
        msg: UserMessage,
        tc: NormalizedToolCall,
        provider_name: str,
        model_name: str,
    ) -> dict[str, Any]:
        tool_def = self._tools.get(tc.name)
        if tool_def is None:
            return {"ok": False, "error": f"Tool {tc.name!r} is not allowed or unknown."}

        if tool_def.target == "server":
            try:
                output = await self._tools.execute_server_tool(tc.name, tc.arguments)
                return {"ok": True, "result": output}
            except Exception as exc:
                return {"ok": False, "error": str(exc)}

        # Client-side tool: check allowlist if client provided one
        if msg.client_tools is not None and tc.name not in msg.client_tools:
            return {"ok": False, "error": f"Client does not support tool {tc.name!r}."}

        loop = asyncio.get_running_loop()
        fut: asyncio.Future[ToolResultMessage] = loop.create_future()
        self._pending_tool_calls[tc.call_id] = fut

        try:
            await self.emit(
                StatusMessage(
                    state="waiting_tool",
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    provider=provider_name,
                    model=model_name,
                    detail=tc.name,
                ).model_dump()
            )
            await self.emit(
                ToolCallMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    call_id=tc.call_id,
                    name=tc.name,
                    arguments=tc.arguments,
                    requires_confirmation=tool_def.requires_confirmation,
                    description=tool_def.description,
                ).model_dump()
            )
            result_msg = await asyncio.wait_for(
                fut,
                timeout=self._settings.tool_call_timeout_seconds,
            )
            if result_msg.ok:
                return {"ok": True, "result": result_msg.result}
            return {"ok": False, "error": result_msg.error or "client_tool_failed"}
        except TimeoutError:
            await self.emit(
                ErrorMessage(
                    conversation_id=msg.conversation_id,
                    turn_id=msg.turn_id,
                    code="tool_timeout",
                    message=f"Timed out waiting for client tool result: {tc.name}",
                ).model_dump()
            )
            return {"ok": False, "error": "tool_timeout"}
        finally:
            self._pending_tool_calls.pop(tc.call_id, None)
