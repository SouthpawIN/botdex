# One orchestrator: BotDex + BotWiki merged

Before 2026-12-01 four things were routing work and one of them was also supposed to be the only
wiki writer:

    ~/BotDex registry          orchestrator       live, hub-backed
    ~/vault/bots               fleet-orchestrator live but its ticker died 2026-11-29 11:20
    ~/vault/bots               senter-wiki-bot    live, claimed single-writer for the wiki
    roster proposal            center-wiki-orchestrator   never built, sat in PROPOSED

They disagreed, so the same topic could be handed to two bots and wiki writes could land from
three directions.

## What it is now

One bot, `orchestrator`, in the BotDex, scope `["botdex","botwiki"]`, `wiki_writer: true`,
absorbs `fleet-orchestrator`, `senter-wiki-bot`, `center-wiki-orchestrator`.

- Runtime: `~/BotDex/default/orchestrator/`, served by `va_hub.py` `POST /orchestrate`.
- Its `instructions.md` is read per request (`botdex.orchestrator_instructions()`), so editing
  that file changes behaviour without restarting the hub.
- Vault: the two old profiles moved to `~/vault/bots/_archive/<slug>-2026-12-01/` with a
  tombstone `SOUL.md`; `bots/index.md`, `topic-bot-map.md` and `agent-roster.md` point at
  `orchestrator` alone.

## Prevention

1. `botdex.create_bot(..., kind="orchestrator")` raises `ValueError` when an orchestrator already
   exists — no second orchestrator can be minted by code.
2. `~/BotDex/dexcheck.py` (`~/bin/dexcheck`) fails on: zero or several orchestrators, a bot folder
   with no registry entry (or the reverse), a vault `SOUL.md` claiming an orchestrator/wiki-writer
   role without being retired, a roster/map line still routing to an absorbed bot, or the loss of
   the guard in `botdex.py`. Exit 0 prints `DEXCHECK CLEAN`.

Run `dexcheck` after any roster change. It is cheap; there is no reason to guess.
