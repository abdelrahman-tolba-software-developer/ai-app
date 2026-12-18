# 0004 — Context budget and deterministic eviction

**Status:** Accepted
**Date:** 2026-12-18

## Context

- `bonsai_generate` fails hard when the tokenised prompt reaches the context window, returning `-1`
  with "prompt longer than context window". An oversized prompt is not degraded, it is refused.
- The window in use is the one `AppGraph.ensureModelLoaded` requested: 8192 tokens at 8 GB of RAM or
  more, otherwise 4096.
- The bridge walks `n_ctx → n_ctx/2 → n_ctx/4` on allocation failure and does not report which rung it
  landed on, so the assembler cannot know the real ceiling.
- The bridge exposes no tokenizer, so no exact token count is available at assembly time.
- An Agent Turn prompt must carry a system header, a tool catalogue, a memory block, a plan state
  block and conversation history at once; history plus four new blocks is exactly what pushes a
  prompt to the ceiling.
- Arabic and CJK text tokenise far denser per character than English, so a per-character estimate is
  optimistic for two of the three scripts this app supports.
- The engine has a single inference permit, so any extra turn spent recovering from a budget mistake
  is expensive.

## Decision

We will assemble every prompt inside a fixed, deterministic Context Budget and evict in a fixed
priority order, never sending a prompt at the ceiling.

- **Token estimation.** Estimate conservatively as `ceil(utf8ByteLength / 2)`. No exact tokenizer is
  added.
- **Safety margin.** Hold back 64 tokens from the window `W` the model was loaded with; treat `W` as
  the ceiling even though the bridge may have landed on a lower rung.
- **Allocation**, in absolute tokens:

  | Block | Cap | Evictable? |
  |---|---|---|
  | Generation reserve | `min(level budget, W / 2)` — 448 tokens for an Agent Turn | never |
  | System prompt and protocol header | 600 | never |
  | Tool catalogue | 900 | truncated by relevance, never below 500 |
  | Memory block | 700 | shrinks to 300 before history is touched |
  | Plan state block | 500 | shrinks to 250 before history is touched |
  | Conversation history | the remainder, at least 400 | yes |

- **Eviction order.** The generation reserve and system header are untouchable; then the tool
  catalogue is truncated by relevance; then the memory block shrinks; then the plan state block
  shrinks; then history is evicted. If the fixed blocks alone still exceed the budget, history is
  dropped entirely and the turn fails with `CONTEXT_TOO_SMALL` rather than sending an oversized
  prompt.
- **Catalogue truncation by relevance.** Tools are ranked against the user's text with the existing
  BM25 ranker over synthetic entries (title = tool name, snippet = description); read-only tools and
  tools holding a standing grant rank first. A tool is never hidden because it needs confirmation.
- **History eviction.** Keep the first user message and the most recent messages; drop whole messages
  from the middle, oldest first, never splitting a message; replace the dropped span with one
  synthetic line, "… N earlier messages omitted …". Dropping a turn drops its ToolStep rows.
- **The unseen ladder.** If a generation returns "prompt longer than context window", the assembler
  halves the budget and retries the same Agent Turn once. If the halved attempt also fails, the turn
  fails with `CONTEXT_TOO_SMALL` and a plain message.
- **No model-based summarisation.** The plan state block — objective, per-step outcomes, last result —
  is the summary, built deterministically from persisted records.
- **Gate.** With the Opt-in Gate off, no tool catalogue, memory block or plan state block is
  allocated, rendered or accounted for; the whole remainder belongs to conversation history.

## Consequences

- This constrains `agent/`'s Context Assembler and every prompt block that registers on the Opt-in
  Gate, and it is what keeps the engine's hard failure unreachable from the agent path.
- `ceil(utf8ByteLength / 2)` overestimates English by roughly a factor of two, so the effective
  history window is smaller than the caps suggest. That is the accepted cost of never overrunning.
- The halve-and-retry path wastes one Agent Turn on a device that silently landed on a lower context
  rung, and the retry itself may fail; `CONTEXT_TOO_SMALL` is a user-visible refusal, not a crash.
- Deterministic eviction means history can be lost mid-conversation with no recovery other than the
  plan state block and the persisted records; a user asking about an evicted turn gets an honest
  answer from stores, not from chat.
- The per-block caps are fixed constants, so a large tool catalogue on a 4096-token window leaves
  history near its 400-token floor.
- **Left open:** the caps were derived from the spec's estimate, not measured against the real token
  cost of a rendered catalogue, memory block and plan state block; the spike measured protocol
  reliability with an empty memory block and an empty plan state block, so the combined prompt size
  is unverified. The block caps should be re-checked against a real assembled Agent Turn.

## Alternatives considered

- **Model-based summarisation of evicted history.** Rejected: it costs an inference permit, it can
  invent history, and it duplicates work the plan state block already does deterministically.
- **Changing the bridge to expose a tokenizer, or to report which context rung it landed on.**
  Rejected: it changes the Bonsai Bridge C ABI and forces the manual iOS prebuilt-archive rebuild and
  relink, for an estimate that is safe without it.
- **A per-character token estimate.** Rejected: it is badly optimistic for Arabic and CJK, which is
  exactly where an overrun would fail hard.
- **Assembling the prompt and relying on the engine's error.** Rejected: the failure is a hard refusal
  of the whole turn, and recovering from it costs an Agent Turn anyway.
- **Dropping the tool catalogue entirely when the prompt is over budget.** Rejected: the model must be
  able to ask for something the user can then approve, so tools are truncated by relevance and never
  removed for needing confirmation.

## References

- `docs/specs/agentic-assistant.md` — "The context budget", "Step result placeholders and the plan
  state block", "Out of Scope"
- `native/bridge/bonsai_bridge.h` (no tokenizer; context-ladder behaviour)
- `shared/src/commonMain/kotlin/com/bonsai/chat/AppGraph.kt` (`ensureModelLoaded`, context size)
- `shared/src/commonMain/kotlin/com/bonsai/chat/search/RagAugmentor.kt` (the BM25 ranker reused for
  catalogue truncation)
- `docs/adr/0001-prompt-level-tool-call-protocol.md` (the Agent Turn this budget serves)
