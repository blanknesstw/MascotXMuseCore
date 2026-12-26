"""WebSocket protocol v1 message schemas."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, Field

PROTOCOL_VERSION = 1


class UsageInfo(BaseModel):
    input_tokens: int | None = None
    output_tokens: int | None = None
    total_tokens: int | None = None


# ---- Client -> Core ----


class UserMessage(BaseModel):
    type: Literal["user_message"] = "user_message"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str = "default"
    turn_id: str
    text: str = Field(min_length=1)
    provider: str | None = None
    model: str | None = None
    client_tools: list[str] | None = None


class ToolResultMessage(BaseModel):
    type: Literal["tool_result"] = "tool_result"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str = "default"
    turn_id: str
    call_id: str
    ok: bool
    result: Any = None
    error: str | None = None


class CancelMessage(BaseModel):
    type: Literal["cancel"] = "cancel"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str = "default"
    turn_id: str


class PingMessage(BaseModel):
    type: Literal["ping"] = "ping"
    protocol_version: int = PROTOCOL_VERSION


# ---- Core -> Client ----


class StatusMessage(BaseModel):
    type: Literal["status"] = "status"
    protocol_version: int = PROTOCOL_VERSION
    state: Literal["idle", "thinking", "streaming", "waiting_tool", "cancelled"]
    conversation_id: str | None = None
    turn_id: str | None = None
    provider: str | None = None
    model: str | None = None
    detail: str | None = None


class AssistantDeltaMessage(BaseModel):
    type: Literal["assistant_delta"] = "assistant_delta"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str
    turn_id: str
    delta: str


class ToolCallMessage(BaseModel):
    type: Literal["tool_call"] = "tool_call"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str
    turn_id: str
    call_id: str
    name: str
    arguments: dict[str, Any] = Field(default_factory=dict)
    requires_confirmation: bool = True
    description: str = ""


class AssistantDoneMessage(BaseModel):
    type: Literal["assistant_done"] = "assistant_done"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str
    turn_id: str
    provider: str
    model: str
    text: str
    usage: UsageInfo = Field(default_factory=UsageInfo)
    cancelled: bool = False


class ErrorMessage(BaseModel):
    type: Literal["error"] = "error"
    protocol_version: int = PROTOCOL_VERSION
    conversation_id: str | None = None
    turn_id: str | None = None
    code: str
    message: str


class PongMessage(BaseModel):
    type: Literal["pong"] = "pong"
    protocol_version: int = PROTOCOL_VERSION


def parse_client_message(
    raw: dict[str, Any],
) -> UserMessage | ToolResultMessage | CancelMessage | PingMessage:
    msg_type = raw.get("type")
    if msg_type == "user_message":
        return UserMessage.model_validate(raw)
    if msg_type == "tool_result":
        return ToolResultMessage.model_validate(raw)
    if msg_type == "cancel":
        return CancelMessage.model_validate(raw)
    if msg_type == "ping":
        return PingMessage.model_validate(raw)
    raise ValueError(f"Unsupported message type: {msg_type!r}")
