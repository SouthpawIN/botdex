#!/usr/bin/env python3
"""BotDex — one bot per topic, one pet per bot, one folder per pet.

The orchestrator takes a rambling dump, splits it into topics, and hands each topic to its own
bot. Bots keep their own folder, history and skills, and run their turns in parallel.

    python3 botdex.py bots
    python3 botdex.py orchestrate "rambling text ..."
    python3 botdex.py ask <slug> "question"
"""
from __future__ import annotations

import json
import os
import queue
import re
import subprocess
import threading
import time
from pathlib import Path

ROOT = Path(os.environ.get("BOTDEX_ROOT", Path.home() / "BotDex"))
REGISTRY = ROOT / "registry.json"
PET_DIR = Path.home() / ".hermes/pets"
HERMES = Path.home() / ".hermes/hermes-agent/.hermes/bin/hermes"
ORCHESTRATOR = "orchestrator"

_LOCK = threading.RLock()
_QUEUES: dict[str, queue.Queue] = {}
_WORKERS: dict[str, threading.Thread] = {}
_LOG = print


def set_logger(fn):
    global _LOG
    _LOG = fn


def _now() -> int:
    return int(time.time())


# ---------------------------------------------------------------- registry

def load_registry() -> dict:
    with _LOCK:
        if REGISTRY.exists():
            try:
                return json.loads(REGISTRY.read_text())
            except Exception:
                pass
        return {"bots": {}}


def save_registry(reg: dict) -> None:
    with _LOCK:
        ROOT.mkdir(parents=True, exist_ok=True)
        tmp = REGISTRY.with_suffix(".tmp")
        tmp.write_text(json.dumps(reg, indent=2))
        tmp.replace(REGISTRY)


def pets() -> list[str]:
    try:
        return sorted(p.name for p in PET_DIR.iterdir()
                      if p.is_dir() and (p / "spritesheet.webp").exists())
    except Exception:
        return ["s0uthpaw"]


def _next_pet(reg: dict) -> str:
    used = [b.get("pet") for b in reg["bots"].values()]
    pool = pets()
    for p in pool:
        if p not in used:
            return p
    return pool[len(used) % len(pool)]


def slugify(text: str, fallback: str = "topic") -> str:
    s = re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")
    s = "-".join(s.split("-")[:4])
    return s or fallback


def bot_dir(bot: dict) -> Path:
    return ROOT / bot.get("project", "default") / bot["slug"]


def create_bot(title: str, project: str = "default", slug: str | None = None,
               kind: str = "bot", instructions: str = "") -> dict:
    reg = load_registry()
    slug = slug or slugify(title)
    # One orchestrator, and it also owns the wiki. A second one splits routing and
    # silently hides work, so refuse instead of creating a rival.
    if kind == "orchestrator":
        others = [s for s, b in reg["bots"].items()
                  if b.get("kind") == "orchestrator" and s != slug]
        if others:
            raise ValueError(f"refused: orchestrator already exists ({', '.join(others)}) — "
                             f"one bot runs BotDex and BotWiki; retire the other first")
    if kind != "orchestrator":
        for s, b in reg["bots"].items():
            if b.get("kind") == "orchestrator" and s == slug:
                raise ValueError(f"refused: {slug} is the orchestrator; it cannot become a plain bot")
    if slug in reg["bots"]:
        return reg["bots"][slug]
    bot = {
        "slug": slug,
        "title": title,
        "project": project,
        "pet": _next_pet(reg),
        "kind": kind,
        "model": "inherit",
        "backend": "hub",
        "permissions": {"read": ["own", "shared"], "shell": False, "network": False},
        "created": _now(),
        "last_active": _now(),
        "turns": 0,
    }
    d = ROOT / project / slug
    for sub in ("skills", "notes", "research", "inbox"):
        (d / sub).mkdir(parents=True, exist_ok=True)
    (d / "bot.json").write_text(json.dumps(bot, indent=2))
    (d / "instructions.md").write_text(
        instructions or f"# {title}\n\nYou are the {title} bot. Stay on this topic; put findings in "
        f"notes/, keep research in research/, grow focused skills in skills/.\n")
    (d / "context.md").write_text(
        f"# Context — {title}\n\nWiki topic: `topics/{slug}/` in the vault (if it exists).\n"
        f"Shared dex research: `{ROOT / 'shared'}`.\n")
    (d / "history.jsonl").write_text("")
    reg["bots"][slug] = bot
    save_registry(reg)
    _LOG(f"[botdex] created {slug} ({bot['pet']}) in {d}")
    return bot


def orchestrator_instructions() -> str:
    """The one orchestrator's standing orders, read fresh so edits take effect without a restart."""
    reg = load_registry()
    o = reg["bots"].get(ORCHESTRATOR) or next(
        (b for b in reg["bots"].values() if b.get("kind") == "orchestrator"), None)
    if not o:
        return ""
    f = ROOT / o.get("project", "default") / o["slug"] / "instructions.md"
    try:
        return f.read_text(errors="replace")[:3000]
    except OSError:
        return ""


def ensure_orchestrator() -> dict:
    reg = load_registry()
    if ORCHESTRATOR in reg["bots"]:
        return reg["bots"][ORCHESTRATOR]
    return create_bot("Orchestrator", project="default", slug=ORCHESTRATOR, kind="orchestrator",
                      instructions="# Orchestrator\n\nSplit rambles into topics, route each topic to "
                                   "its own bot, answer at the top level only. Never do a bot's work "
                                   "yourself.\n")


def list_bots() -> list[dict]:
    ensure_orchestrator()
    reg = load_registry()
    out = []
    for b in reg["bots"].values():
        d = bot_dir(b)
        b = dict(b)
        b["path"] = str(d)
        b["skills"] = sorted(p.name for p in (d / "skills").glob("*")) if (d / "skills").exists() else []
        b["notes"] = len(list((d / "notes").glob("*"))) if (d / "notes").exists() else 0
        out.append(b)
    return sorted(out, key=lambda b: (-b.get("last_active", 0), b["slug"]))


# ---------------------------------------------------------------- agent turns

def _hermes(prompt: str, cwd: Path, timeout: int = 240) -> str:
    proc = subprocess.run(
        [str(HERMES), "-z", prompt], cwd=str(cwd), capture_output=True, text=True,
        timeout=timeout,
        env={**os.environ, "PATH": f"{HERMES.parent}:{os.environ.get('PATH', '')}",
             "HERMES_NO_COLOR": "1", "NO_COLOR": "1"})
    out = re.sub(r"^(session:.*\n)+", "", (proc.stdout or "").strip()).strip()
    if not out and proc.returncode != 0:
        out = f"(agent failed rc={proc.returncode}) {proc.stderr[-300:]}"
    return out


def bot_prompt(bot: dict, text: str, history: list[dict]) -> str:
    d = bot_dir(bot)
    instructions = (d / "instructions.md")
    context = (d / "context.md")
    skills = sorted(p.name for p in (d / "skills").glob("*")) if (d / "skills").exists() else []
    tail = "\n".join(f"{h['who']}: {h['said']}" for h in history[-6:])
    parts = [
        f"You are the '{bot['title']}' bot in BotDex. You work in {d} — your own folder. "
        "Stay on your topic, keep answers spoken-length unless asked to go deep, no markdown tables.",
        "Your standing orders:\n" + (instructions.read_text() if instructions.exists() else ""),
        "Your context:\n" + (context.read_text() if context.exists() else ""),
        ("Focused skills you have grown: " + ", ".join(skills)) if skills else "",
        ("Conversation so far:\n" + tail) if tail else "",
        f"user: {text}",
    ]
    return "\n\n".join(p for p in parts if p)


def record(bot: dict, who: str, said: str) -> None:
    d = bot_dir(bot)
    with _LOCK:
        with (d / "history.jsonl").open("a") as f:
            f.write(json.dumps({"t": _now(), "who": who, "said": said}) + "\n")
        reg = load_registry()
        if bot["slug"] in reg["bots"]:
            reg["bots"][bot["slug"]]["last_active"] = _now()
            reg["bots"][bot["slug"]]["turns"] = reg["bots"][bot["slug"]].get("turns", 0) + 1
            save_registry(reg)


def history_of(bot: dict, limit: int = 12) -> list[dict]:
    p = bot_dir(bot) / "history.jsonl"
    if not p.exists():
        return []
    lines = p.read_text().strip().splitlines()[-limit:]
    out = []
    for line in lines:
        try:
            out.append(json.loads(line))
        except Exception:
            pass
    return out


def ask(slug: str, text: str, timeout: int = 240) -> str:
    reg = load_registry()
    bot = reg["bots"].get(slug)
    if not bot:
        raise KeyError(f"no bot {slug}")
    reply = _hermes(bot_prompt(bot, text, history_of(bot)), bot_dir(bot), timeout=timeout)
    record(bot, "user", text)
    record(bot, "bot", reply)
    return reply


# ---------------------------------------------------------------- orchestrator

ORCH_SCHEMA = """Return ONLY JSON, no prose, no code fence:
{"reply": "<one or two sentences to the human, what you filed and what happens next>",
 "topics": [{"title": "<short human title>", "slug": "<kebab-case, <=4 words>",
             "project": "<short project name, kebab-case; reuse an existing one when it fits>",
             "fragment": "<the part of the ramble that belongs to this topic, tightened>",
             "instructions": "<2-3 sentences of standing orders for this bot>"}]}"""


def orchestrate(text: str, timeout: int = 240) -> dict:
    ensure_orchestrator()
    reg = load_registry()
    existing = "\n".join(f"- {b['slug']} ({b.get('project')}): {b['title']}"
                         for s, b in reg["bots"].items() if b.get("kind") != "orchestrator")
    standing = orchestrator_instructions()
    prompt = (
        (f"Standing instructions for you (authoritative):\n{standing}\n\n" if standing else "") +
        "You are the BotDex orchestrator. The human is dumping thoughts; several unrelated topics "
        "are tangled together. Split them, one bot per topic.\n\n"
        "Rules: never invent a topic the human did not raise; continue an existing bot when the "
        "topic matches it (match meaning, not wording); keep fragments faithful to what they said.\n\n"
        f"Existing bots:\n{existing or '(none yet)'}\n\n{ORCH_SCHEMA}\n\nRamble:\n{text}\n")
    raw = _hermes(prompt, ROOT, timeout=timeout)
    data = _parse_json(raw)
    if not data:
        return {"error": "orchestrator did not return JSON", "raw": raw[:800]}

    created, continued, tasks = [], [], []
    for t in data.get("topics", [])[:8]:
        title = str(t.get("title") or t.get("slug") or "topic")[:60]
        slug = slugify(str(t.get("slug") or title))
        project = slugify(str(t.get("project") or "default"), "default")
        fragment = str(t.get("fragment") or text)[:4000]
        known = load_registry()["bots"]
        if slug in known:
            bot = known[slug]
            continued.append(bot["slug"])
        else:
            match = next((b for b in known.values() if b["title"].lower() == title.lower()), None)
            if not match:
                match = _best_match(title, fragment, known)
            if match:
                bot = match
                continued.append(bot["slug"])
            else:
                bot = create_bot(title, project=project, slug=slug,
                                 instructions=str(t.get("instructions") or ""))
                created.append(bot["slug"])
        tasks.append({"bot": bot["slug"], "fragment": fragment})

    for task in tasks:
        enqueue(task["bot"], task["fragment"])
    return {"reply": str(data.get("reply") or "").strip(),
            "created": created, "continued": continued, "tasks": tasks}


def _words(s: str) -> set[str]:
    stop = {"the", "a", "an", "to", "of", "for", "and", "on", "in", "with", "my", "it", "is", "be",
            "like", "that", "this", "so", "we", "i", "need", "needs", "want", "should"}
    return {w for w in re.findall(r"[a-z0-9]+", s.lower()) if w not in stop and len(w) > 2}


def _best_match(title: str, fragment: str, known: dict) -> dict | None:
    """Same topic, different words: the orchestrator invents slugs, so match on meaning."""
    want = _words(title + " " + fragment)
    best, score = None, 0.0
    for bot in known.values():
        if bot.get("kind") == "orchestrator":
            continue
        have = _words(bot["title"] + " " + bot["slug"].replace("-", " "))
        union = want | have
        if not union:
            continue
        j = len(want & have) / len(union)
        if j > score:
            best, score = bot, j
    return best if score >= 0.34 else None


def _parse_json(raw: str) -> dict | None:
    for candidate in (raw, re.sub(r"^```(?:json)?|```$", "", raw.strip(), flags=re.M)):
        try:
            return json.loads(candidate)
        except Exception:
            pass
    m = re.search(r"\{.*\}", raw, re.S)
    if m:
        try:
            return json.loads(m.group(0))
        except Exception:
            pass
    return None


# ---------------------------------------------------------------- per-bot workers

def enqueue(slug: str, text: str) -> None:
    q = _QUEUES.get(slug)
    if q is None:
        q = queue.Queue()
        _QUEUES[slug] = q
        w = threading.Thread(target=_worker, args=(slug, q), name=f"botdex-{slug}", daemon=True)
        _WORKERS[slug] = w
        w.start()
    q.put(text)


def _worker(slug: str, q: queue.Queue) -> None:
    while True:
        text = q.get()
        try:
            prompt = ("You were just spun up from the human's ramble. This is the part that belongs "
                      f"to you:\n\n{text}\n\nDo this: write what you understood into "
                      "notes/inbox.md (append, with a timestamp), then answer in two sentences "
                      "saying what you understood and the first thing you are going to do.")
            reg = load_registry()
            bot = reg["bots"].get(slug)
            if not bot:
                continue
            _LOG(f"[botdex] {slug} working")
            reply = _hermes(bot_prompt(bot, prompt, history_of(bot)), bot_dir(bot))
            record(bot, "user", text)
            record(bot, "bot", reply)
            _LOG(f"[botdex] {slug} done: {reply[:90]}")
        except Exception as e:
            _LOG(f"[botdex] {slug} error: {type(e).__name__}: {e}")
        finally:
            q.task_done()


def drain(timeout: int = 240) -> None:
    """Wait for every queued bot task to finish (the CLI would otherwise exit first)."""
    end = time.time() + timeout
    while time.time() < end:
        pending = [s for s, q in _QUEUES.items() if q.unfinished_tasks]
        if not pending:
            return
        time.sleep(1)


# ---------------------------------------------------------------- cli

def main() -> None:
    import sys
    if len(sys.argv) < 2:
        print(__doc__)
        return
    cmd = sys.argv[1]
    if cmd == "bots":
        for b in list_bots():
            print(f"{b['slug']:22} {b['pet']:12} {b['project']:14} turns={b.get('turns', 0):3}  {b['title']}")
    elif cmd == "orchestrate":
        result = orchestrate(" ".join(sys.argv[2:]))
        drain()
        print(json.dumps(result, indent=2))
    elif cmd == "ask":
        print(ask(sys.argv[2], " ".join(sys.argv[3:])))
    else:
        print(__doc__)


if __name__ == "__main__":
    main()
