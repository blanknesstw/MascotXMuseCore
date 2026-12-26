"""Manual provider registry (no automatic routing in v0.1)."""

from __future__ import annotations

from muse_core.config import Settings
from muse_core.providers.base import ModelAdapter, ProviderError
from muse_core.providers.gemini import GeminiAdapter
from muse_core.providers.ollama import OllamaAdapter


class ProviderRegistry:
    def __init__(self, default_provider: str) -> None:
        self.default_provider = default_provider
        self._providers: dict[str, ModelAdapter] = {}

    def register(self, adapter: ModelAdapter) -> None:
        self._providers[adapter.name] = adapter

    def get(self, name: str | None = None) -> ModelAdapter:
        key = (name or self.default_provider).strip().lower()
        adapter = self._providers.get(key)
        if adapter is None:
            raise ProviderError(
                f"Unknown provider: {key!r}. Available: {sorted(self._providers)}",
                code="unknown_provider",
            )
        return adapter

    def list_info(self) -> list[dict]:
        return [adapter.info() for adapter in self._providers.values()]


def create_default_provider_registry(settings: Settings) -> ProviderRegistry:
    registry = ProviderRegistry(default_provider=settings.default_provider)
    registry.register(
        GeminiAdapter(
            api_key=settings.gemini_api_key,
            api_keys=settings.gemini_api_keys_list(),
            default_model=settings.gemini_model,
        )
    )
    registry.register(
        OllamaAdapter(
            base_url=settings.ollama_base_url,
            default_model=settings.ollama_model,
        )
    )
    return registry
