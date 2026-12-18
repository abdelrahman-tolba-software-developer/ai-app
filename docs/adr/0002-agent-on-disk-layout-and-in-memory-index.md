# 0002 — Agent on-disk layout: JSON files, atomic writes, in-memory index

**Status:** Accepted
**Date:** 2026-12-18

## Context

- The existing stores take `(fs: FileSystem, rootDir: String)` by constructor injection, serialize
  with `kotlinx.serialization` and `ignoreUnknownKeys = true`, wrap IO in `runCatching` and degrade
  to an empty or default result, and are tested against `FakeFileSystem`
  (`SettingsStore`, `ChatRepository`, `ModelDownloader`, and already `agent/memory/MemoryStore.kt`).
- `ModelDownloader` already relies on an okio atomic-rename compatibility helper — delete-then-move
  with a copy fallback — so an atomic promote path exists in the repository.
- `ChatRepository` rewrites a whole conversation file on every change and re-reads the whole
  directory to list. That is acceptable for a handful of conversations and wrong for the agent data.
- The agent layer needs a write-ahead record per step attempt, deduplication by idempotency key,
  and a plan that survives a process kill between two transitions. A torn write is therefore not a
  cosmetic defect: it can make a dispatched step indistinguishable from an undispatched one.
- No SQL library, no DataStore and no database dependency exists anywhere in the repository, and the
  shared module targets both Android and iOS from one common source set.
- A corrupt file must never crash a screen and must never silently disappear; the app's existing
  honesty contract already requires degradation over failure.

## Decision

We will persist all agent data as JSON over the constructor-injected Okio `FileSystem`, with atomic
promote on every write and an in-memory index that is the only thing reads consult.

- **Layout**, under the same root the existing stores use:

  ```
  agent/plans/<planId>.json               one plan, rewritten atomically on every transition
  agent/receipts/<idempotencyKey>.json    one receipt per step attempt, keyed by filename
  agent/memory/<memoryId>.json            one memory item
  agent/schedules/<scheduleId>.json       one schedule
  agent/grants.json                       the grant list, small, user-inspectable, pretty-printed
  agent/action-log/<yyyyMMdd>.jsonl       append-only action history, one line per attempt
  ```

- **Contract.** Every store takes `(fs, rootDir)`, uses `ignoreUnknownKeys = true`, and degrades to an
  empty result rather than throwing.
- **Atomic writes.** Every write goes to `<name>.tmp` in the same directory, is flushed, and is then
  promoted with the repository's existing okio atomic-rename compatibility helper. A torn write
  leaves either the previous file or the new one, never a half-written plan.
- **The item files are the only source of truth.** There is no separate on-disk index file: an index
  that can desync from its items is a second source of truth.
- **In-memory index.** Each store builds its index once at construction by listing its directory and
  parsing each file, then serves every read from memory and updates memory on every write. No
  operation re-reads the directory or re-parses unrelated files.
- **Quarantine, not deletion.** A file that fails to parse is renamed to `<name>.corrupt`, the index
  records the quarantine, and the permissions screen shows a "needs attention" row.
- **Receipt pruning.** Receipts older than 90 days belonging to settled plans are deleted at startup;
  a receipt for an unsettled step is never pruned.
- The conversation store's rewrite-everything-and-re-read-everything behaviour is deliberately **not**
  copied, and the conversation store itself is not replaced.

## Consequences

- This constrains `agent/store/` — the plan store, receipt store, action log, grant store, schedule
  store and memory store — and every store test starts from the `ChatRepositoryTest` shape over
  `FakeFileSystem`.
- Correctness of the crash window depends on the promote ordering: the receipt must be durable before
  a tool is invoked, so the write path is a correctness dependency, not a performance detail.
- The in-memory index costs resident memory proportional to the number of stored items and a
  directory listing at construction, and it makes concurrent writers from another process unsafe by
  construction — acceptable because the app is the only writer.
- There is no query engine. Retrieval beyond the in-memory index (memory retrieval) reuses the
  existing BM25 ranker over in-memory records rather than a database query.
- `agent/grants.json` being a single user-inspectable file is a deliberate exception to one-file-per-
  item, justified by its size and by the requirement that a user can read it.
- The action log is append-only `.jsonl`, so it is the one file that is not rewritten atomically as a
  whole; a torn final line is a log defect, never a plan or receipt defect.
- **Left open:** the spec fixes the 90-day receipt pruning rule and the 30-day memory tombstone purge
  but does not say how a quarantined `.corrupt` file is eventually collected, nor whether receipts
  for plans that were never settled are retained indefinitely. Those remain undecided.

## Alternatives considered

- **SQLDelight or Room.** Rejected: a new dependency in a shared KMP module for data that is read
  whole and ranked in memory, at the cost of schema migrations and a platform-specific driver seam,
  when the existing `(fs, rootDir)` pattern already covers every store and is testable with
  `FakeFileSystem`.
- **A separate on-disk index file.** Rejected: it can desync from the item files, and a desynced
  index would silently drop or resurrect a plan step — the exact failure the receipt protocol exists
  to prevent.
- **Copying `ChatRepository`'s whole-file rewrite and full directory re-read.** Rejected: it re-parses
  unrelated files on every read and makes the receipt write path needlessly expensive.
- **Deleting an unparseable file.** Rejected: it destroys evidence. Quarantine preserves the bytes and
  surfaces them in the permissions screen.
- **DataStore or a preferences-backed store.** Rejected: it does not fit per-item records with
  atomic per-file promote, and it would add a second persistence idiom to the repository.

## References

- `docs/specs/agentic-assistant.md` — "Persistence layout, atomic writes and the in-memory index",
  "Idempotency, write-ahead receipts and the crash window"
- `shared/src/commonMain/kotlin/com/bonsai/chat/agent/memory/MemoryStore.kt` (first store on this
  pattern)
- `shared/src/commonMain/kotlin/com/bonsai/chat/chat/ChatRepository.kt`,
  `shared/src/commonMain/kotlin/com/bonsai/chat/download/ModelDownloader.kt`
- `docs/adr/0006-three-axis-plan-model.md` (what the receipts record)
