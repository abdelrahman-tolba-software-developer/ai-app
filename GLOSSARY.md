# Glossary

## How to use this file

Shared vocabulary for this repository. Use these terms verbatim in code, comments, issues,
PRs and commit messages instead of coining synonyms. Every entry below names something that
exists in the codebase today; if you introduce a new concept, add it here in the same
change. Layout rules live in `docs/agents/domain.md`.

## Terms

### Bonsai

The model family the app runs (`prism-ml/Ternary-Bonsai-2-*` GGUF repos on Hugging Face).
The catalog ships four sizes: 2B, 4B, 9B and 2.5-27B.

### Bonsai Bridge

The stable C ABI between Kotlin and native inference, declared in
`native/bridge/bonsai_bridge.h` and implemented in `bonsai_bridge.cpp`. While the header is
unchanged, swapping the llama.cpp submodule needs no Kotlin changes.

### AppGraph

The hand-wired composition root (`shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt`).
An `object` whose `init()` builds every service — stores, downloader, repositories, engine,
search, speech/voice and `ChatViewModel` — once per platform entry point. There is no DI
framework.

### Model Catalog

`ModelCatalog` in `models/ModelCatalog.kt`: the single source of truth mapping user-facing
model names to Hugging Face repos, files, byte sizes, SHA-256 hashes and minimum RAM. It
also decides the default, the RAM-based recommendation and which models are visible.

### Model Downloader

`ModelDownloader` in `download/ModelDownloader.kt`: streams a GGUF file to disk with resume
(`.part` file plus `download.state.json`), ETag/Range validation, SHA-256 verification and a
retry ladder. It also resolves which file of a model is used.

### RAG Augmentor

`RagAugmentor` in `search/RagAugmentor.kt`: search → fetch top pages → chunk → BM25-rank
against the query → inject a bounded context block. Failures degrade to "answer without
sources" with a notice rather than failing the turn.

### Stream Partitioner

`StreamPartitioner` in `thinking/StreamPartitioner.kt`: splits a raw token stream into
`(thinking, answer)` deltas at the chain-of-thought delimiters, correctly handling markers
split across chunks and partial delimiters.

### Thinking Mode

Whether a turn produces a chain-of-thought trace at all, driven by
`ReasoningLevel.thinkingEnabled` and consumed by `StreamPartitioner`. When off (Quick),
everything the model emits is the answer.

### Reasoning Level

`ReasoningLevel` in `thinking/ReasoningLevel.kt`: `QUICK`, `STANDARD`, `EXTENDED`, `DEEP`.
Each level fixes a thinking token budget, an answer token budget, a wall-clock cap and the
sampling parameters, so reasoning depth is a setting rather than a prompt.

### Quantization Packing (Q2_0 / PQ2_0 / PTQ1_0 / MTP)

The GGUF weight packing of a model file, surfaced in the UI as a chip by
`quantOf(file)` in `ui/common/Format.kt`. `Q2_0` is the mainline-compatible stock packing;
`PQ2_0` and `PTQ1_0` are PrismML-fork ternary packings, and `MTP` is the fork-only
multi-token-prediction head used for speculative decoding.

### Stock Path / Fork Path

The two native build variants. Stock path = the pinned `ggml-org/llama.cpp` submodule and
`Q2_0` files, which is what the app ships today. Fork path = the PrismML fork with
`PQ2_0`/`PTQ1_0`/`MTP` files, gated behind `ModelDownloader.useForkQuants` and the upgrade
gate in `native/PIN.md`.

### ToolStep

A visible unit of work around an answer ("Loading model", "Searched the web"), recorded on
a message as `ToolStep(id, label, detail, status)` with `ToolStepStatus { RUNNING, DONE,
FAILED }`. Rendered as chips by `ui/chat/ToolStepChips.kt`.

### Tool

One capability the assistant can invoke, declared by `agent/tools/Tool.kt`: its name, its
argument shape, its side effect, its confirmation policy, its retry safety, whether it may run
in the background and its timeout. Failure is returned as a value, never thrown. Real
implementations delegate to the `agent/platform` integration seam; tests use hand-written fakes.

### Opt-in Gate

`AgentGate` in `agent/AgentGate.kt`: the single decision point for the whole agent surface,
reading `AppSettings.agentEnabled` (default `false`) on every check. Every agent entry point —
the pre-turn hook in `ChatViewModel`, the prompt blocks, the Orchestrator, the memory and plan
command parsers, the Schedule store and platform schedulers, the notification-action entry
points and the briefing builder — goes through it, so no path bypasses the switch. While it is
off no prompt block is rendered, no hook runs and no wrapped action is invoked; a turn is the
plain chat turn. Toggling it never writes to or deletes stored data, and enabling it requests no
permission and preloads nothing.

### Agent Prompt Block

One agent-side contribution to a prompt — the tool catalogue, the memory block or the plan state
block — registered on the Opt-in Gate and rendered only while the gate is on.

### Schedule

One persisted future trigger, declared by `agent/schedule/Schedule.kt` and stored one JSON file
per Schedule under `agent/schedules/<scheduleId>.json` by `agent/schedule/ScheduleStore.kt`.
It carries the identifier, title, mode (`REMINDER` today, `AUTOMATION` from the automation
ticket), trigger, the wall-clock local time and zone captured at creation, the plan template
and grant it depends on, the next and last fire times, the Timing Mode it was last armed with,
and its state. Writes are atomic and reads are served from an in-memory index built once.

### Schedule State

Where a Schedule is in its life: `ACTIVE`, `SNOOZED`, `COMPLETED`, `CANCELLED` or `MISSED`.
A reminder in the reminder-mode ticket moves only between `ACTIVE` and `COMPLETED`; snooze,
missed-occurrence handling and cancellation belong to their own tickets.

### Timing Mode

The precision a trigger was actually armed with: `INEXACT` or `EXACT`. `INEXACT` is the
default and the only mode the app asks for; `EXACT` is used only when the platform reports the
user already granted the exact-alarm permission themselves. The mode the platform actually used
is stored on the Schedule, and every surface that shows a reminder states the fifteen-minute
tolerance of an inexact one.

### Platform Scheduler

The seam between a Schedule and the operating system's time trigger, declared in
`agent/platform/PlatformScheduler.kt` and bound per platform through `platformScheduler()`:
`AlarmManager` plus a boot receiver on Android, `UNCalendarNotificationTrigger` on iOS. It has
no method that acquires a permission — only a query for one the user already granted — so "the
app never asks for the exact-alarm permission" is a property of the seam rather than a rule
every call site must remember.

### Platform Notifier

The seam that posts a reminder notification, declared in `agent/platform/PlatformNotifier.kt`
and bound through `platformNotifier()`: one `NotificationChannel` on Android,
`UNUserNotificationCenter` on iOS. Notification actions are deliberately not part of it yet.

### Schedule Command

An explicit user instruction that asks for a reminder ("remind me at 5pm to call mom",
«ذكرني الساعة ٥ مساء أن أتصل بأمي»), recognised deterministically by
`agent/schedule/ScheduleCommandParser.kt` from the one intent table in
`agent/schedule/ScheduleIntentTable.kt` — never by the model. Every form, day word, meridiem,
title connector and recurrence marker exists once per language under the same id, and the tests
assert that parity row by row. A Memory Command claims a turn before a Schedule Command does.
