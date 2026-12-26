"""Unified Model Adapter interface preserving per-provider capabilities."""

from __future__ import annotations

from abc import ABC, abstractmethod
from collections.abc import AsyncIterator
from dataclasses import dataclass, field
from typing import Any, Literal

from muse_core.protocol import UsageInfo


class ProviderError(RuntimeError):
    """Raised when a model provider request fails."""

    def __init__(self, message: str, *, code: str = "provider_error") -> None:
        super().__init__(message)
        self.code = code


@dataclass(slots=True)
class ProviderCapabilities:
    streaming: bool = True
    tool_calling: bool = True
    vision: bool = False
    local: bool = False


@dataclass(slots=True)
class NormalizedToolCall:
    call_id: str
    name: str
    arguments: dict[str, Any] = field(default_factory=dict)
    raw_metadata: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        data: dict[str, Any] = {
            "call_id": self.call_id,
            "name": self.name,
            "arguments": self.arguments,
        }
        if self.raw_metadata:
            data["raw_metadata"] = self.raw_metadata
        return data


@dataclass(slots=True)
class ChatMessage:
    role: Literal["system", "user", "assistant", "tool"]
    content: str = ""
    tool_calls: list[NormalizedToolCall] = field(default_factory=list)
    tool_call_id: str | None = None
    tool_name: str | None = None


@dataclass(slots=True)
class StreamEvent:
    kind: Literal["text_delta", "tool_call", "usage", "done"]
    text: str = ""
    tool_call: NormalizedToolCall | None = None
    usage: UsageInfo | None = None
    finish_reason: str | None = None


class ModelAdapter(ABC):
    name: str
    default_model: str
    capabilities: ProviderCapabilities

    @abstractmethod
    def is_configured(self) -> bool:
        """Return True if this provider has required settings (e.g. API key)."""

    @abstractmethod
    def stream_chat(
        self,
        messages: list[ChatMessage],
        *,
        model: str | None = None,
        tools: list[dict[str, Any]] | None = None,
        temperature: float | None = None,
    ) -> AsyncIterator[StreamEvent]:
        """Stream normalized text deltas, tool calls, and token usage."""

    def info(self) -> dict[str, Any]:
        return {
            "name": self.name,
            "default_model": self.default_model,
            "configured": self.is_configured(),
            "capabilities": {
                "streaming": self.capabilities.streaming,
                "tool_calling": self.capabilities.tool_calling,
                "vision": self.capabilities.vision,
                "local": self.capabilities.local,
            },
        }
