"""Tool registry supporting both server-side and client-side tool routing."""

from __future__ import annotations

import inspect
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any, Literal

ToolTarget = Literal["server", "client"]
ToolHandler = Callable[[dict[str, Any]], Any | Awaitable[Any]]


@dataclass(slots=True)
class ToolDefinition:
    name: str
    description: str
    parameters: dict[str, Any]
    target: ToolTarget
    requires_confirmation: bool = False
    handler: ToolHandler | None = None
    metadata: dict[str, Any] = field(default_factory=dict)

    def to_schema(self) -> dict[str, Any]:
        return {
            "name": self.name,
            "description": self.description,
            "parameters": self.parameters,
        }


class ToolRegistry:
    """Allowlist-based tool registry separating server and client execution."""

    def __init__(self) -> None:
        self._tools: dict[str, ToolDefinition] = {}

    def register(self, tool: ToolDefinition) -> None:
        if tool.target == "server" and tool.handler is None:
            raise ValueError(f"Server tool {tool.name!r} requires a handler")
        self._tools[tool.name] = tool

    def get(self, name: str) -> ToolDefinition | None:
        return self._tools.get(name)

    def list_tools(
        self,
        *,
        client_allowlist: list[str] | None = None,
    ) -> list[ToolDefinition]:
        tools: list[ToolDefinition] = []
        for tool in self._tools.values():
            if tool.target == "client" and client_allowlist is not None:
                if tool.name not in client_allowlist:
                    continue
            tools.append(tool)
        return tools

    async def execute_server_tool(self, name: str, arguments: dict[str, Any]) -> Any:
        tool = self._tools.get(name)
        if tool is None:
            raise KeyError(f"Unknown tool: {name}")
        if tool.target != "server" or tool.handler is None:
            raise ValueError(f"Tool {name!r} is not a server tool")
        result = tool.handler(arguments)
        if inspect.isawaitable(result):
            return await result
        return result
