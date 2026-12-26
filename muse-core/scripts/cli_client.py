"""Simple CLI test client simulating DeskMascot 2.0 over WebSocket.

Usage:
    uv run python scripts/cli_client.py --url ws://127.0.0.1:8000/ws --token <TOKEN>
    uv run python scripts/cli_client.py --provider ollama
"""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import uuid
from typing import Any

import websockets


async def _ainput(prompt: str) -> str:
    return await asyncio.to_thread(input, prompt)


async def run_client(url: str, token: str, provider: str | None, conversation_id: str) -> None:
    headers = {"Authorization": f"Bearer {token}"}
    async with websockets.connect(url, additional_headers=headers) as ws:
        print(f"已連線到 {url} (conversation={conversation_id})")
        print("指令：/provider <gemini|ollama>、/quit\n")

        current_provider = provider
        while True:
            # Drain any pending idle status messages before prompting
            while True:
                try:
                    raw = await asyncio.wait_for(ws.recv(), timeout=0.05)
                    msg = json.loads(raw)
                    if msg.get("type") == "status":
                        print(
                            f"[status] {msg.get('state')} "
                            f"({msg.get('provider')}/{msg.get('model')}) "
                            f"{msg.get('detail') or ''}".rstrip()
                        )
                except TimeoutError:
                    break

            try:
                user_text = (await _ainput("You> ")).strip()
            except (EOFError, KeyboardInterrupt):
                print("\n離開。")
                return

            if not user_text:
                continue
            if user_text == "/quit":
                return
            if user_text.startswith("/provider "):
                current_provider = user_text.split(" ", 1)[1].strip() or None
                print(f"已切換 provider 為：{current_provider}")
                continue

            turn_id = f"turn_{uuid.uuid4().hex[:8]}"
            payload: dict[str, Any] = {
                "type": "user_message",
                "protocol_version": 1,
                "conversation_id": conversation_id,
                "turn_id": turn_id,
                "text": user_text,
            }
            if current_provider:
                payload["provider"] = current_provider
            await ws.send(json.dumps(payload, ensure_ascii=False))

            started_stream = False
            while True:
                raw = await ws.recv()
                msg = json.loads(raw)
                mtype = msg.get("type")

                if mtype == "assistant_delta":
                    if not started_stream:
                        print("Muse> ", end="", flush=True)
                        started_stream = True
                    print(msg["delta"], end="", flush=True)

                elif mtype == "tool_call":
                    if started_stream:
                        print()
                        started_stream = False
                    print(
                        f"\n[client tool_call] {msg['name']}({json.dumps(msg['arguments'], ensure_ascii=False)})"
                    )
                    if msg.get("requires_confirmation"):
                        ans = (await _ainput("允許模擬執行嗎？[y/N] ")).strip().lower()
                        ok = ans in ("y", "yes")
                    else:
                        ok = True
                    result_msg = {
                        "type": "tool_result",
                        "protocol_version": 1,
                        "conversation_id": conversation_id,
                        "turn_id": turn_id,
                        "call_id": msg["call_id"],
                        "ok": ok,
                        "result": {"simulated": True, "tool": msg["name"]} if ok else None,
                        "error": None if ok else "user_denied",
                    }
                    await ws.send(json.dumps(result_msg, ensure_ascii=False))

                elif mtype == "error":
                    if started_stream:
                        print()
                        started_stream = False
                    print(f"[error:{msg.get('code')}] {msg.get('message')}")

                elif mtype == "assistant_done":
                    if started_stream:
                        print()
                    usage = msg.get("usage") or {}
                    print(
                        f"[done] {msg.get('provider')}/{msg.get('model')} "
                        f"tokens={usage.get('total_tokens')} cancelled={msg.get('cancelled')}\n"
                    )
                    break


def main() -> None:
    parser = argparse.ArgumentParser(description="Muse Core WebSocket CLI test client")
    parser.add_argument("--url", default="ws://127.0.0.1:8000/ws")
    parser.add_argument("--token", default=os.environ.get("MUSE_API_TOKEN", ""))
    parser.add_argument("--provider", default=None)
    parser.add_argument("--conversation", default="cli_test")
    args = parser.parse_args()

    if not args.token:
        raise SystemExit("請提供 --token 或設定環境變數 MUSE_API_TOKEN")

    asyncio.run(run_client(args.url, args.token, args.provider, args.conversation))


if __name__ == "__main__":
    main()
