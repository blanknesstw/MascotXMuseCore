"""Unit and integration tests for Muse Core v0.1."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from muse_core.config import Settings
from muse_core.protocol import UsageInfo
from muse_core.providers.base import (
    ChatMessage,
    ModelAdapter,
    NormalizedToolCall,
    ProviderCapabilities,
    StreamEvent,
)
from muse_core.providers.gemini import GeminiAdapter
from muse_core.providers.registry import ProviderRegistry
from muse_core.storage.sqlite import SQLiteConversationStore
from muse_core.tools.builtins import create_default_tool_registry
from muse_core.app import create_app


class FakeAdapter(ModelAdapter):
    """Deterministic adapter for testing streaming, tools, and cancellation."""

    name = "fake"
    default_model = "fake-1"
    capabilities = ProviderCapabilities(streaming=True, tool_calling=True, local=True)

    def __init__(self, script: list[list[StreamEvent]], *, delay: float = 0.0) -> None:
        self._script = script
        self._call_index = 0
        self._delay = delay
        self.received_messages: list[list[ChatMessage]] = []

    def is_configured(self) -> bool:
        return True

    async def stream_chat(
        self,
        messages: list[ChatMessage],
        *,
        model: str | None = None,
        tools: list[dict[str, Any]] | None = None,
        temperature: float | None = None,
    ) -> AsyncIterator[StreamEvent]:
        self.received_messages.append(list(messages))
        idx = min(self._call_index, len(self._script) - 1)
        self._call_index += 1
        for event in self._script[idx]:
            if self._delay:
                await asyncio.sleep(self._delay)
            yield event


def _build_client(
    tmp_path: Path,
    adapter: ModelAdapter,
    *,
    token: str = "test-secret",
) -> tuple[TestClient, SQLiteConversationStore]:
    cfg = Settings(
        muse_api_token=token,
        default_provider=adapter.name,
        db_path=str(tmp_path / "test.db"),
    )
    providers = ProviderRegistry(default_provider=adapter.name)
    providers.register(adapter)
    tools = create_default_tool_registry()
    store = SQLiteConversationStore(cfg.db_path)
    app = create_app(settings=cfg, providers=providers, tools=tools, store=store)
    return TestClient(app), store


def test_health_and_auth(tmp_path: Path) -> None:
    adapter = FakeAdapter([[StreamEvent(kind="done")]])
    client, store = _build_client(tmp_path, adapter)
    try:
        health = client.get("/health")
        assert health.status_code == 200
        assert health.json()["status"] == "ok"

        assert client.get("/providers").status_code == 401
        ok_resp = client.get("/providers", headers={"Authorization": "Bearer test-secret"})
        assert ok_resp.status_code == 200
        assert ok_resp.json()["default_provider"] == "fake"
    finally:
        store.close()


def test_ws_streaming_and_persistence(tmp_path: Path) -> None:
    adapter = FakeAdapter(
        [
            [
                StreamEvent(kind="text_delta", text="你好，"),
                StreamEvent(kind="text_delta", text="我是 Muse。"),
                StreamEvent(
                    kind="usage",
                    usage=UsageInfo(input_tokens=10, output_tokens=5, total_tokens=15),
                ),
                StreamEvent(kind="done"),
            ]
        ]
    )
    client, store = _build_client(tmp_path, adapter)
    try:
        with client.websocket_connect("/ws", headers={"Authorization": "Bearer test-secret"}) as ws:
            hello = ws.receive_json()
            assert hello["type"] == "status"
            assert hello["detail"] == "connected"

            ws.send_json(
                {
                    "type": "user_message",
                    "conversation_id": "c1",
                    "turn_id": "t1",
                    "text": "嗨",
                }
            )

            events = []
            while True:
                msg = ws.receive_json()
                events.append(msg)
                if msg["type"] == "status" and msg["state"] == "idle":
                    break

            deltas = "".join(e["delta"] for e in events if e["type"] == "assistant_delta")
            assert deltas == "你好，我是 Muse。"
            done = next(e for e in events if e["type"] == "assistant_done")
            assert done["cancelled"] is False
            assert done["usage"]["total_tokens"] == 15

        msgs = store.get_messages("c1")
        assert [m["role"] for m in msgs] == ["user", "assistant"]
        assert msgs[1]["content"] == "你好，我是 Muse。"
    finally:
        store.close()


def test_ws_server_tool_call(tmp_path: Path) -> None:
    adapter = FakeAdapter(
        [
            [
                StreamEvent(
                    kind="tool_call",
                    tool_call=NormalizedToolCall(
                        call_id="srv_1",
                        name="get_current_time",
                        arguments={},
                    ),
                ),
                StreamEvent(kind="done"),
            ],
            [
                StreamEvent(kind="text_delta", text="已取得時間。"),
                StreamEvent(kind="done"),
            ],
        ]
    )
    client, store = _build_client(tmp_path, adapter)
    try:
        with client.websocket_connect("/ws?token=test-secret") as ws:
            assert ws.receive_json()["type"] == "status"
            ws.send_json(
                {
                    "type": "user_message",
                    "conversation_id": "c_srv",
                    "turn_id": "t_srv",
                    "text": "現在幾點？",
                }
            )

            events = []
            while True:
                msg = ws.receive_json()
                events.append(msg)
                if msg["type"] == "status" and msg["state"] == "idle":
                    break

            assert not any(e["type"] == "tool_call" for e in events)
            done = next(e for e in events if e["type"] == "assistant_done")
            assert done["text"] == "已取得時間。"
            second_round_msgs = adapter.received_messages[1]
            assert any(m.role == "tool" and m.tool_name == "get_current_time" for m in second_round_msgs)
    finally:
        store.close()


def test_ws_client_tool_roundtrip(tmp_path: Path) -> None:
    adapter = FakeAdapter(
        [
            [
                StreamEvent(
                    kind="tool_call",
                    tool_call=NormalizedToolCall(
                        call_id="cli_1",
                        name="set_alarm",
                        arguments={"hour": 7, "minute": 0, "label": "起床"},
                    ),
                ),
                StreamEvent(kind="done"),
            ],
            [
                StreamEvent(kind="text_delta", text="鬧鐘已設定完成。"),
                StreamEvent(kind="done"),
            ],
        ]
    )
    client, store = _build_client(tmp_path, adapter)
    try:
        with client.websocket_connect("/ws", headers={"Authorization": "Bearer test-secret"}) as ws:
            assert ws.receive_json()["type"] == "status"
            ws.send_json(
                {
                    "type": "user_message",
                    "conversation_id": "c_cli",
                    "turn_id": "t_cli",
                    "text": "幫我設七點鬧鐘",
                }
            )

            seen_tool_call = None
            events = []
            while True:
                msg = ws.receive_json()
                events.append(msg)
                if msg["type"] == "tool_call":
                    seen_tool_call = msg
                    assert msg["name"] == "set_alarm"
                    assert msg["requires_confirmation"] is True
                    ws.send_json(
                        {
                            "type": "tool_result",
                            "conversation_id": "c_cli",
                            "turn_id": "t_cli",
                            "call_id": msg["call_id"],
                            "ok": True,
                            "result": {"scheduled": True},
                        }
                    )
                if msg["type"] == "status" and msg["state"] == "idle":
                    break

            assert seen_tool_call is not None
            done = next(e for e in events if e["type"] == "assistant_done")
            assert done["text"] == "鬧鐘已設定完成。"
    finally:
        store.close()


def test_ws_rejects_bad_token(tmp_path: Path) -> None:
    adapter = FakeAdapter([[StreamEvent(kind="done")]])
    client, store = _build_client(tmp_path, adapter)
    try:
        with pytest.raises(Exception):
            with client.websocket_connect("/ws", headers={"Authorization": "Bearer wrong"}):
                pass
    finally:
        store.close()


def test_gemini_payload_preserves_thought_signature() -> None:
    adapter = GeminiAdapter(api_key="dummy-key", default_model="gemini-2.5-flash")
    messages = [
        ChatMessage(role="system", content="你是助理"),
        ChatMessage(role="user", content="現在幾點？"),
        ChatMessage(
            role="assistant",
            content="",
            tool_calls=[
                NormalizedToolCall(
                    call_id="c1",
                    name="get_current_time",
                    arguments={},
                    raw_metadata={"thoughtSignature": "sig-xyz"},
                )
            ],
        ),
        ChatMessage(
            role="tool",
            content='{"ok": true, "result": {"time": "22:00"}}',
            tool_call_id="c1",
            tool_name="get_current_time",
        ),
    ]
    payload = adapter._build_payload(messages, tools=None, temperature=None)
    assert payload["systemInstruction"]["parts"][0]["text"] == "你是助理"
    model_part = payload["contents"][1]["parts"][0]
    assert model_part["thoughtSignature"] == "sig-xyz"
    assert model_part["functionCall"]["name"] == "get_current_time"
    tool_part = payload["contents"][2]["parts"][0]
    assert tool_part["functionResponse"]["name"] == "get_current_time"
