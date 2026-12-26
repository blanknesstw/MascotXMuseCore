"""Local Ollama /api/chat streaming adapter."""

from __future__ import annotations

import json
import uuid
from collections.abc import AsyncIterator
from typing import Any

import httpx

from muse_core.protocol import UsageInfo
from muse_core.providers.base import (
    ChatMessage,
    ModelAdapter,
    NormalizedToolCall,
    ProviderCapabilities,
    ProviderError,
    StreamEvent,
)


class OllamaAdapter(ModelAdapter):
    name = "ollama"
    capabilities = ProviderCapabilities(
        streaming=True,
        tool_calling=True,
        vision=False,
        local=True,
    )

    def __init__(
        self,
        *,
        base_url: str = "http://127.0.0.1:11434",
        default_model: str = "qwen2.5:7b",
        timeout: float = 180.0,
    ) -> None:
        self._base_url = base_url.rstrip("/")
        self.default_model = default_model
        self._timeout = timeout

    def is_configured(self) -> bool:
        return bool(self._base_url)

    def _build_payload(
        self,
        messages: list[ChatMessage],
        model: str,
        tools: list[dict[str, Any]] | None,
        temperature: float | None,
    ) -> dict[str, Any]:
        ollama_messages: list[dict[str, Any]] = []
        for msg in messages:
            if msg.role in ("system", "user"):
                ollama_messages.append({"role": msg.role, "content": msg.content})
            elif msg.role == "assistant":
                entry: dict[str, Any] = {"role": "assistant", "content": msg.content}
                if msg.tool_calls:
                    entry["tool_calls"] = [
                        {
                            "function": {
                                "name": tc.name,
                                "arguments": tc.arguments,
                            }
                        }
                        for tc in msg.tool_calls
                    ]
                ollama_messages.append(entry)
            elif msg.role == "tool":
                ollama_messages.append(
                    {
                        "role": "tool",
                        "content": msg.content,
                    }
                )

        payload: dict[str, Any] = {
            "model": model,
            "messages": ollama_messages,
            "stream": True,
        }
        if tools:
            payload["tools"] = [
                {
                    "type": "function",
                    "function": {
                        "name": t["name"],
                        "description": t.get("description", ""),
                        "parameters": t.get("parameters", {"type": "object", "properties": {}}),
                    },
                }
                for t in tools
            ]
        if temperature is not None:
            payload["options"] = {"temperature": temperature}
        return payload

    async def stream_chat(
        self,
        messages: list[ChatMessage],
        *,
        model: str | None = None,
        tools: list[dict[str, Any]] | None = None,
        temperature: float | None = None,
    ) -> AsyncIterator[StreamEvent]:
        selected_model = model or self.default_model
        url = f"{self._base_url}/api/chat"
        payload = self._build_payload(messages, selected_model, tools, temperature)

        try:
            async with httpx.AsyncClient(timeout=self._timeout) as client:
                async with client.stream("POST", url, json=payload) as resp:
                    if resp.status_code >= 400:
                        body = await resp.aread()
                        detail = body.decode("utf-8", errors="replace")[:500]
                        raise ProviderError(
                            f"Ollama returned HTTP {resp.status_code}: {detail}"
                        )

                    async for line in resp.aiter_lines():
                        if not line:
                            continue
                        try:
                            chunk = json.loads(line)
                        except json.JSONDecodeError:
                            continue

                        if chunk.get("error"):
                            raise ProviderError(f"Ollama error: {chunk['error']}")

                        message = chunk.get("message") or {}
                        content = message.get("content")
                        if content:
                            yield StreamEvent(kind="text_delta", text=content)

                        for raw_tc in message.get("tool_calls") or []:
                            fn = raw_tc.get("function") or {}
                            args = fn.get("arguments")
                            if isinstance(args, str):
                                try:
                                    args = json.loads(args)
                                except json.JSONDecodeError:
                                    args = {}
                            tc = NormalizedToolCall(
                                call_id=raw_tc.get("id") or f"call_{uuid.uuid4().hex[:12]}",
                                name=fn.get("name", ""),
                                arguments=args if isinstance(args, dict) else {},
                            )
                            yield StreamEvent(kind="tool_call", tool_call=tc)

                        if chunk.get("done"):
                            in_tok = chunk.get("prompt_eval_count")
                            out_tok = chunk.get("eval_count")
                            total_tok = (
                                (in_tok or 0) + (out_tok or 0)
                                if in_tok is not None or out_tok is not None
                                else None
                            )
                            yield StreamEvent(
                                kind="usage",
                                usage=UsageInfo(
                                    input_tokens=in_tok,
                                    output_tokens=out_tok,
                                    total_tokens=total_tok,
                                ),
                            )
                            yield StreamEvent(
                                kind="done",
                                finish_reason=chunk.get("done_reason"),
                            )
        except httpx.HTTPError as exc:
            raise ProviderError(
                f"Cannot reach Ollama at {self._base_url}: {exc}"
            ) from exc
