"""Google Gemini REST/SSE streaming adapter (v1beta)."""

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

GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta"


def _strip_unsupported_schema_fields(schema: Any) -> Any:
    """Keep JSON Schema compatible with Gemini OpenAPI-subset Schema."""
    if isinstance(schema, list):
        return [_strip_unsupported_schema_fields(item) for item in schema]
    if not isinstance(schema, dict):
        return schema

    allowed_keys = {
        "type",
        "format",
        "description",
        "nullable",
        "enum",
        "items",
        "properties",
        "required",
        "minimum",
        "maximum",
    }
    cleaned: dict[str, Any] = {}
    for key, value in schema.items():
        if key not in allowed_keys:
            continue
        if key == "properties" and isinstance(value, dict):
            cleaned[key] = {
                prop_name: _strip_unsupported_schema_fields(prop_val)
                for prop_name, prop_val in value.items()
            }
        else:
            cleaned[key] = _strip_unsupported_schema_fields(value)
    return cleaned


class GeminiAdapter(ModelAdapter):
    """Calls Gemini streamGenerateContent?alt=sse with httpx.

    Uses the `x-goog-api-key` header so the secret never appears in URLs/logs.
    Preserves `thoughtSignature` metadata on function calls for Gemini 2.5+
    multi-turn tool calling compatibility.
    """

    name = "gemini"
    capabilities = ProviderCapabilities(
        streaming=True,
        tool_calling=True,
        vision=True,
        local=False,
    )

    def __init__(
        self,
        *,
        api_key: str = "",
        api_keys: list[str] | None = None,
        default_model: str = "gemini-3.5-flash-lite",
        api_base: str = GEMINI_API_BASE,
        timeout: float = 120.0,
    ) -> None:
        merged: list[str] = []
        seen: set[str] = set()
        for raw in [*(api_keys or []), *api_key.split(",")]:
            k = raw.strip()
            if k and k not in seen:
                seen.add(k)
                merged.append(k)
        self._api_keys = merged
        self._key_index = 0
        self.default_model = default_model
        self._api_base = api_base.rstrip("/")
        self._timeout = timeout

    def is_configured(self) -> bool:
        return bool(self._api_keys)

    def _build_payload(
        self,
        messages: list[ChatMessage],
        tools: list[dict[str, Any]] | None,
        temperature: float | None,
    ) -> dict[str, Any]:
        system_parts: list[dict[str, Any]] = []
        contents: list[dict[str, Any]] = []

        for msg in messages:
            if msg.role == "system":
                if msg.content:
                    system_parts.append({"text": msg.content})
                continue

            if msg.role == "user":
                contents.append({"role": "user", "parts": [{"text": msg.content}]})
                continue

            if msg.role == "assistant":
                parts: list[dict[str, Any]] = []
                if msg.content:
                    parts.append({"text": msg.content})
                for tc in msg.tool_calls:
                    part: dict[str, Any] = {
                        "functionCall": {
                            "name": tc.name,
                            "args": tc.arguments,
                        }
                    }
                    thought_sig = tc.raw_metadata.get("thoughtSignature")
                    if thought_sig:
                        part["thoughtSignature"] = thought_sig
                    parts.append(part)
                if parts:
                    contents.append({"role": "model", "parts": parts})
                continue

            if msg.role == "tool":
                try:
                    parsed = json.loads(msg.content)
                    response_obj = parsed if isinstance(parsed, dict) else {"result": parsed}
                except json.JSONDecodeError:
                    response_obj = {"result": msg.content}
                part = {
                    "functionResponse": {
                        "name": msg.tool_name or "unknown_tool",
                        "response": response_obj,
                    }
                }
                # Merge consecutive tool responses into one user content block
                if (
                    contents
                    and contents[-1]["role"] == "user"
                    and all("functionResponse" in p for p in contents[-1]["parts"])
                ):
                    contents[-1]["parts"].append(part)
                else:
                    contents.append({"role": "user", "parts": [part]})

        payload: dict[str, Any] = {"contents": contents}
        if system_parts:
            payload["systemInstruction"] = {"parts": system_parts}
        if tools:
            declarations = [
                {
                    "name": t["name"],
                    "description": t.get("description", ""),
                    "parameters": _strip_unsupported_schema_fields(t.get("parameters", {})),
                }
                for t in tools
            ]
            payload["tools"] = [{"functionDeclarations": declarations}]
        if temperature is not None:
            payload["generationConfig"] = {"temperature": temperature}
        return payload

    async def stream_chat(
        self,
        messages: list[ChatMessage],
        *,
        model: str | None = None,
        tools: list[dict[str, Any]] | None = None,
        temperature: float | None = None,
    ) -> AsyncIterator[StreamEvent]:
        if not self.is_configured():
            raise ProviderError(
                "GEMINI_API_KEY is not configured.",
                code="provider_not_configured",
            )

        selected_model = model or self.default_model
        url = f"{self._api_base}/models/{selected_model}:streamGenerateContent?alt=sse"
        payload = self._build_payload(messages, tools, temperature)

        last_usage: UsageInfo | None = None
        finish_reason: str | None = None
        total_keys = len(self._api_keys)

        try:
            async with httpx.AsyncClient(timeout=self._timeout) as client:
                for attempt in range(total_keys):
                    idx = (self._key_index + attempt) % total_keys
                    headers = {
                        "x-goog-api-key": self._api_keys[idx],
                        "Content-Type": "application/json",
                    }
                    async with client.stream("POST", url, headers=headers, json=payload) as resp:
                        if resp.status_code in (429, 403) and attempt + 1 < total_keys:
                            await resp.aread()
                            self._key_index = (idx + 1) % total_keys
                            continue
                        if resp.status_code >= 400:
                            body = await resp.aread()
                            detail = body.decode("utf-8", errors="replace")[:500]
                            raise ProviderError(
                                f"Gemini API returned HTTP {resp.status_code}: {detail}"
                            )
                        self._key_index = idx

                    async for line in resp.aiter_lines():
                        if not line or not line.startswith("data:"):
                            continue
                        raw_data = line[5:].strip()
                        if not raw_data or raw_data == "[DONE]":
                            continue
                        try:
                            chunk = json.loads(raw_data)
                        except json.JSONDecodeError:
                            continue

                        usage_meta = chunk.get("usageMetadata")
                        if isinstance(usage_meta, dict):
                            last_usage = UsageInfo(
                                input_tokens=usage_meta.get("promptTokenCount"),
                                output_tokens=usage_meta.get("candidatesTokenCount"),
                                total_tokens=usage_meta.get("totalTokenCount"),
                            )

                        candidates = chunk.get("candidates") or []
                        if not candidates:
                            continue
                        cand = candidates[0]
                        if cand.get("finishReason"):
                            finish_reason = cand["finishReason"]

                        parts = (cand.get("content") or {}).get("parts") or []
                        for part in parts:
                            if "text" in part and part["text"] and not part.get("thought"):
                                yield StreamEvent(kind="text_delta", text=part["text"])
                            elif "functionCall" in part:
                                fc = part["functionCall"]
                                raw_meta: dict[str, Any] = {}
                                if "thoughtSignature" in part:
                                    raw_meta["thoughtSignature"] = part["thoughtSignature"]
                                args = fc.get("args")
                                tc = NormalizedToolCall(
                                    call_id=fc.get("id") or f"call_{uuid.uuid4().hex[:12]}",
                                    name=fc.get("name", ""),
                                    arguments=args if isinstance(args, dict) else {},
                                    raw_metadata=raw_meta,
                                )
                                yield StreamEvent(kind="tool_call", tool_call=tc)
        except httpx.HTTPError as exc:
            raise ProviderError(f"Gemini request failed: {exc}") from exc

        if last_usage is not None:
            yield StreamEvent(kind="usage", usage=last_usage)
        yield StreamEvent(kind="done", finish_reason=finish_reason)
