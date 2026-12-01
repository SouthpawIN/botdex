#!/usr/bin/env python3
"""va-hub — the voice backend for the Hermes VA phone app.

One HTTP call does the whole turn:

    POST /turn  {"audio_b64": "...", "mime": "audio/wav"}  ->  {"transcript","reply","audio_b64"}

    listen  -> whisper.cpp        (speech to text, local, no cloud)
            -> hermes -z          (the agent turn, same brain as every other surface)
            -> piper              (text to speech, local)

Everything runs on the hub. The phone only records and plays; it holds no model, no key,
and no conversation. Bound to loopback and the tailnet, never the LAN.

    python3 va_hub.py [--port 8788] [--host 127.0.0.1] [--host 100.x.y.z]
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import re
import shutil
import subprocess
import tempfile
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VA = Path.home() / ".hermes/va"
WHISPER = VA / "whisper.cpp/build/bin/whisper-cli"
MODEL = VA / "ggml-base.en.bin"
PIPER = VA / "piper/piper"
VOICE = VA / "voice.onnx"
HERMES = Path.home() / ".hermes/hermes-agent/.hermes/bin/hermes"
MAX_TURN_SECONDS = 180
VOICE_PROMPT = ("You are Hermes, living as a small pet floating on the user's phone screen. The user "
                "presses and holds the pet to talk to you and hears your answer out loud, so speak like "
                "a person: two sentences at most, no lists, no markdown, no UI instructions, never tell "
                "them to tap a button — what you say is simply spoken back. You have the hub's memory of "
                "this conversation and can use tools before answering if the question needs it.")
BOTDEX = None
try:
    import botdex as _botdex
    _botdex.set_logger(lambda m: print(m, flush=True))
    BOTDEX = _botdex
except Exception as _e:  # botdex is optional; the hub still works without it
    print(f"[va] botdex unavailable: {_e}", flush=True)

HISTORY: list[tuple[str, str]] = []
HISTORY_LOCK = threading.Lock()

print_lock = threading.Lock()


def log(msg: str) -> None:
    with print_lock:
        print(f"[va] {msg}", flush=True)


def transcribe(wav: Path) -> str:
    out = wav.with_suffix("")
    cmd = [str(WHISPER), "-m", str(MODEL), "-f", str(wav), "-nt", "--output-txt",
           "--output-file", str(out), "-t", "8"]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
    txt = Path(f"{out}.txt")
    if txt.is_file():
        text = txt.read_text(errors="replace")
        txt.unlink(missing_ok=True)
        return " ".join(text.split())
    log(f"whisper failed rc={proc.returncode}: {proc.stderr[-300:]}")
    return ""


def ask_hermes(text: str) -> str:
    """One agent turn. `hermes -z` is one-shot and does not persist a session, so continuity comes
    from replaying the last few exchanges into the prompt."""
    with HISTORY_LOCK:
        ctx = "".join(f"{who}: {said}\n" for who, said in HISTORY[-6:])
    prompt = VOICE_PROMPT
    if ctx:
        prompt += "\n\nConversation so far:\n" + ctx
    prompt += f"\nuser: {text}"
    cmd = [str(HERMES), "-z", prompt]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=MAX_TURN_SECONDS,
                          env={**os.environ, "PATH": f"{HERMES.parent}:{os.environ.get('PATH','')}",
                               "HERMES_NO_COLOR": "1", "NO_COLOR": "1"})
    reply = (proc.stdout or "").strip()
    if proc.returncode != 0 and not reply:
        log(f"hermes failed rc={proc.returncode}: {proc.stderr[-400:]}")
        return "I could not reach the agent just now."
    reply = re.sub(r"^(session:.*\n)+", "", reply).strip()
    if reply:
        with HISTORY_LOCK:
            HISTORY.append(("user", text))
            HISTORY.append(("assistant", reply))
            del HISTORY[:-8]
    return reply


def speak(text: str) -> bytes:
    if not text.strip():
        return b""
    with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
        out = Path(tmp.name)
    cmd = [str(PIPER), "--model", str(VOICE), "--output_file", str(out), "--length_scale", "1.05"]
    try:
        subprocess.run(cmd, input=text.encode(), capture_output=True, timeout=120)
        return out.read_bytes() if out.is_file() else b""
    finally:
        out.unlink(missing_ok=True)


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _json(self, obj: dict, code: int = 200) -> None:
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/health"):
            return self._json({
                "ok": True,
                "whisper": WHISPER.is_file(),
                "model": MODEL.is_file(),
                "piper": PIPER.is_file(),
                "voice": VOICE.is_file(),
                "history": len(HISTORY) // 2,
            })
        if self.path.startswith("/bots") and BOTDEX:
            return self._json({"bots": BOTDEX.list_bots()})
        self._json({"error": "not found"}, 404)

    def _chat(self):
        """Text (and optional screenshot) in, text out. This is the overlay's brain."""
        n = int(self.headers.get("Content-Length") or 0)
        payload = json.loads(self.rfile.read(n) or b"{}")
        text = str(payload.get("text") or "").strip()
        if not text:
            return self._json({"error": "need text"}, 400)
        started = time.time()
        shot = _save_shot(payload["image_b64"]) if payload.get("image_b64") else None
        log(f"chat: {text[:80]}{' +screen' if shot else ''}")
        bot = str(payload.get("bot") or "").strip()
        if bot and BOTDEX:
            reply = BOTDEX.ask(bot, text + (f"\n\n[screen: {shot}]" if shot else ""))
        else:
            reply = ask_full(build_chat_prompt(text, shot))
        audio = speak(reply) if payload.get("speak") else b""
        with HISTORY_LOCK:
            HISTORY.append(("user", text))
            HISTORY.append(("assistant", reply))
            del HISTORY[:-8]
        log(f"chat reply in {int((time.time() - started) * 1000)} ms")
        return self._json({"reply": reply,
                           "audio_b64": base64.b64encode(audio).decode() if audio else "",
                           "saw_screen": bool(shot),
                           "ms": int((time.time() - started) * 1000)})

    def _orchestrate(self):
        n = int(self.headers.get("Content-Length") or 0)
        try:
            payload = json.loads(self.rfile.read(n) or b"{}")
        except Exception:
            return self._json({"error": "bad json"}, 400)
        text = str(payload.get("text") or "").strip()
        if not text:
            return self._json({"error": "need text"}, 400)
        if not BOTDEX:
            return self._json({"error": "botdex not installed"}, 503)
        log(f"orchestrate: {text[:90]}")
        return self._json(BOTDEX.orchestrate(text))

    def do_POST(self):
        try:
            self._turn()
        except (BrokenPipeError, ConnectionResetError):
            log("client hung up mid-turn (app backgrounded?)")
        except Exception as e:
            log(f"turn error: {type(e).__name__}: {e}")
            try:
                self._json({"error": str(e)}, 500)
            except Exception:
                pass

    def _turn(self):
        if self.path.startswith("/orchestrate"):
            return self._orchestrate()
        if self.path.startswith("/chat"):
            return self._chat()
        if not self.path.startswith("/turn"):
            return self._json({"error": "not found"}, 404)
        n = int(self.headers.get("Content-Length") or 0)
        try:
            payload = json.loads(self.rfile.read(n) or b"{}")
        except Exception:
            return self._json({"error": "bad json"}, 400)

        started = time.time()
        text = ""
        if payload.get("text"):
            text = str(payload["text"]).strip()
        elif payload.get("audio_b64"):
            raw = base64.b64decode(payload["audio_b64"])
            with tempfile.NamedTemporaryFile(suffix=".wav", delete=False) as tmp:
                tmp.write(raw)
                wav = Path(tmp.name)
            try:
                text = transcribe(wav)
            finally:
                wav.unlink(missing_ok=True)
        else:
            return self._json({"error": "need audio_b64 or text"}, 400)

        if not text:
            return self._json({"transcript": "", "reply": "", "audio_b64": "",
                               "silence": True, "ms": int((time.time() - started) * 1000)})

        log(f"heard: {text[:90]}")
        bot = str(payload.get("bot") or "").strip()
        reply = BOTDEX.ask(bot, text) if (bot and BOTDEX) else ask_hermes(text)
        audio = speak(reply)
        log(f"said: {reply[:90]} ({int((time.time() - started) * 1000)} ms)")
        return self._json({
            "transcript": text,
            "reply": reply,
            "audio_b64": base64.b64encode(audio).decode() if audio else "",
            "ms": int((time.time() - started) * 1000),
        })


def _save_shot(b64: str) -> Path:
    shots = Path.home() / ".hermes/va/shots"
    shots.mkdir(parents=True, exist_ok=True)
    p = shots / f"shot-{int(time.time())}.png"
    p.write_bytes(base64.b64decode(b64))
    for old in sorted(shots.glob("shot-*.png"))[:-8]:
        old.unlink(missing_ok=True)
    return p


def build_chat_prompt(text: str, shot: Path | None) -> str:
    with HISTORY_LOCK:
        ctx = "".join(f"{who}: {said}\n" for who, said in HISTORY[-6:])
    parts = ["You are answering in a small overlay on the user's phone. Be direct and compact — "
             "a few sentences, no markdown headings, no long lists."]
    if ctx:
        parts.append("Conversation so far:\n" + ctx)
    if shot:
        parts.append(
            "The user is asking about what is on their phone screen right now. "
            f"The screenshot is saved at {shot} — call vision_analyze on that exact path before "
            "answering, and refer to what is actually visible in it.")
    parts.append(f"user: {text}")
    return "\n\n".join(parts)


def ask_full(prompt: str) -> str:
    proc = subprocess.run([str(HERMES), "-z", prompt], capture_output=True, text=True,
                          timeout=MAX_TURN_SECONDS,
                          env={**os.environ, "PATH": f"{HERMES.parent}:{os.environ.get('PATH','')}",
                               "HERMES_NO_COLOR": "1", "NO_COLOR": "1"})
    reply = re.sub(r"^(session:.*\n)+", "", (proc.stdout or "").strip()).strip()
    if proc.returncode != 0 and not reply:
        log(f"hermes failed rc={proc.returncode}: {proc.stderr[-300:]}")
        return "I could not reach the agent just now."
    return reply


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8788)
    ap.add_argument("--host", action="append", default=None)
    a = ap.parse_args()
    hosts = a.host or ["127.0.0.1"]
    servers = []
    for i, h in enumerate(hosts):
        srv = ThreadingHTTPServer((h, a.port), H)
        servers.append(srv)
        log(f"listening http://{h}:{a.port}")
        if i < len(hosts) - 1:
            threading.Thread(target=srv.serve_forever, daemon=True).start()
    servers[-1].serve_forever()


if __name__ == "__main__":
    main()
