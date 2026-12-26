"""Application configuration loaded from environment variables / .env."""

from __future__ import annotations

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    muse_host: str = Field(default="127.0.0.1")
    muse_port: int = Field(default=8000, ge=1, le=65535)
    muse_api_token: str = Field(default="")

    default_provider: str = Field(default="gemini")

    gemini_api_key: str = Field(default="")
    gemini_api_keys: str = Field(default="")
    gemini_model: str = Field(default="gemini-3.5-flash-lite")

    ollama_base_url: str = Field(default="http://127.0.0.1:11434")
    ollama_model: str = Field(default="qwen2.5:7b")

    db_path: str = Field(default="./data/muse.db")
    tool_call_timeout_seconds: float = Field(default=60.0, gt=0)
    max_tool_rounds: int = Field(default=5, ge=1, le=20)
    system_prompt: str = Field(
        default=(
            "你是 Project Muse，一位運行在使用者個人設備上的友善、簡潔、注重隱私的 AI 助理。"
            "預設使用繁體中文回覆；當使用者的需求適合透過工具完成時，主動呼叫對應工具。"
        )
    )


    def gemini_api_keys_list(self) -> list[str]:
        """Return deduplicated Gemini API keys from GEMINI_API_KEY / GEMINI_API_KEYS."""
        raw = f"{self.gemini_api_key},{self.gemini_api_keys}"
        seen: set[str] = set()
        keys: list[str] = []
        for part in raw.split(","):
            k = part.strip()
            if k and k not in seen:
                seen.add(k)
                keys.append(k)
        return keys


def get_settings() -> Settings:
    return Settings()
