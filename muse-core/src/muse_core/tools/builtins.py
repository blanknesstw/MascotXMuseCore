"""Built-in starter tools for Project Muse v0.1."""

from __future__ import annotations

from datetime import datetime
from typing import Any

from muse_core.tools.registry import ToolDefinition, ToolRegistry


def _get_current_time(_args: dict[str, Any]) -> dict[str, str]:
    now = datetime.now().astimezone()
    return {
        "iso": now.isoformat(timespec="seconds"),
        "date": now.strftime("%Y-%m-%d"),
        "time": now.strftime("%H:%M:%S"),
        "weekday": now.strftime("%A"),
        "timezone": str(now.tzinfo),
    }


def create_default_tool_registry() -> ToolRegistry:
    registry = ToolRegistry()

    # Server-side read-only tool
    registry.register(
        ToolDefinition(
            name="get_current_time",
            description="取得目前桌機系統的日期、時間、星期與時區。",
            parameters={
                "type": "object",
                "properties": {},
            },
            target="server",
            requires_confirmation=False,
            handler=_get_current_time,
        )
    )

    # Client-side Android tools (executed by DeskMascot 2.0 via WebSocket tool_call)
    registry.register(
        ToolDefinition(
            name="set_alarm",
            description="在手機上設定鬧鐘。屬於會變更設備狀態的操作，執行前需要使用者確認。",
            parameters={
                "type": "object",
                "properties": {
                    "hour": {
                        "type": "integer",
                        "description": "小時（0-23）",
                        "minimum": 0,
                        "maximum": 23,
                    },
                    "minute": {
                        "type": "integer",
                        "description": "分鐘（0-59）",
                        "minimum": 0,
                        "maximum": 59,
                    },
                    "label": {
                        "type": "string",
                        "description": "鬧鐘標籤（選填）",
                    },
                },
                "required": ["hour", "minute"],
            },
            target="client",
            requires_confirmation=True,
        )
    )

    registry.register(
        ToolDefinition(
            name="create_reminder",
            description="在手機上建立提醒事項。執行前需要使用者確認。",
            parameters={
                "type": "object",
                "properties": {
                    "title": {
                        "type": "string",
                        "description": "提醒標題",
                    },
                    "iso_time": {
                        "type": "string",
                        "description": "提醒時間（ISO 8601 格式，選填）",
                    },
                    "notes": {
                        "type": "string",
                        "description": "補充說明（選填）",
                    },
                },
                "required": ["title"],
            },
            target="client",
            requires_confirmation=True,
        )
    )

    registry.register(
        ToolDefinition(
            name="create_calendar_event",
            description="在手機行事曆中建立事件。執行前需要使用者確認。",
            parameters={
                "type": "object",
                "properties": {
                    "title": {
                        "type": "string",
                        "description": "事件標題",
                    },
                    "start_iso": {
                        "type": "string",
                        "description": "開始時間（ISO 8601 格式）",
                    },
                    "end_iso": {
                        "type": "string",
                        "description": "結束時間（ISO 8601 格式，選填）",
                    },
                    "notes": {
                        "type": "string",
                        "description": "補充說明（選填）",
                    },
                },
                "required": ["title", "start_iso"],
            },
            target="client",
            requires_confirmation=True,
        )
    )

    return registry
