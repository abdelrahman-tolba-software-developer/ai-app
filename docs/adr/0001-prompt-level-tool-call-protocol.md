# 0001 — Prompt-level tool-calling protocol with no Bonsai Bridge change

**Status:** Accepted
**Date:** 2026-12-18

## Context

- The Bonsai Bridge C ABI (`native/bridge/bonsai_bridge.h`) exposes sampling knobs only — penalties,
  `top_k`, `top_p`, `min_p`, temperature, `dist`. There is no grammar sampler and no JSON-schema
  sampler, so guaranteed-valid tool JSON cannot be produced without a C ABI change.
- The mechanism a prompt protocol needs already exists: `TurnParams` carries `stopTags` and
  `assistantPrefix` (`shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt`), and
  `ReasoningLevel.assistantPrefix()` already emits a pre-closed think block for Quick
  (`shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt`).
- Ticket 01 measured the protocol before this decision: twenty fixed requests (8 single-tool, 5
  three-step plans, 4 no-tool, 3 with a step dependency) against the shipped 2B, 4B and 9B weights,
  on a host build of the unmodified bridge. Raw data: `.scratch/spike/results/{2B,4B,9B}/`; record:
  `.scratch/agentic-assistant/spike-01-tool-call-reliability.md`.
- Measured, opener prefilled as the assistant prefix: every no-tool request produced a valid bogus
  tool call on the 4B (4/4) and the 9B (4/4); the 2B produced a bogus call or an invented `none`
  tool on all four. With the opener prefilled, "no tool needed" is unexpressible.
- Measured, pre-closed think block as the prefix: the frame was still opened on 16/16 tool requests at
  every size, frame-on-no-tool fell to 0/4 (4B, 9B) and 1/4 (2B), and nothing truncated at the
  384-token cap.
- Repair turns rescued 33% (2B), 0% (4B) and 50% (9B) of failures; the 4B re-emitted a payload
  byte-identical to its first attempt under greedy decoding.
- Well-formed-but-wrong plans: 100% of well-formed plans on the 2B, 25% on the 4B, 0% on the 9B. The
  4B invented a destructive step.
- The longest plan turn was 240 (2B), 175 (4B) and 165 (9B) tokens against a 384-token cap. The
  residual failures were brace slips at 150–165 tokens — an unclosed outer plan object — not
  planning-comprehension failures.
- Measurement limits: a host machine (Apple M5, Metal, all layers offloaded), not a device; twenty
  requests with subsets of n = 4 to n = 8, so one request moves a percentage by 12–25 points; the
  correctness check is coarse, so every plan-correctness figure is an **upper bound**.

## Decision

We will implement tool calling as a prompt-level JSON protocol in common Kotlin and will change
nothing under `native/`.

- **Frame and parameters.** One JSON object per Agent Turn, framed by `<<TOOL>>` and `<<END>>`, with
  `<<END>>` plus the template end-of-turn markers as stop tags. Agent Turn parameters stay greedy
  and do not inherit from the Reasoning Level: `temperature 0.0`, `topK 1`, `topP 1.0`, `minP 0`,
  `presencePenalty 0`, `repeatPenalty 1.0`, `repeatLastN 64`, `maxTokens 384`, Thinking Mode off.
- **Assistant prefix.** We will use the app's existing pre-closed think block
  (`<think>\n\n</think>\n\n`) and let the model open the frame. We will **not** prefill the opener.
- **Repair.** Exactly one repair turn per Agent Turn, never two, and only for structural parse or
  validation errors. A payload that only a repair turn made usable still goes through the
  confirmation card.
- **Planning shape.** One whole-plan turn — the model emits the whole ordered `steps` array at once.
  One-call-per-turn stays in reserve as a fallback, not as the default.
- **Agent Turn cap.** Six per plan, unchanged.
- **Confirmation card.** It carries primary weight: the full ordered step list with tool names and
  **resolved** argument values rather than placeholders; mandatory for any plan of two or more steps
  regardless of the per-tool NEVER / ALWAYS / GRANTABLE policy; never skipped for a destructive tool
  inside a multi-step plan.
- **Model gating.** The 9B is enabled. The 4B is enabled only with the plan closing-shape hint in the
  system prompt and a mandatory plan card. The 2B may not plan at all; at most single read-only calls
  behind a confirmation card.
- **Fallback order** if reliability is poor in the app, applied in this order and changing nothing
  under `native/`:
  1. Pre-closed think prefix instead of the opener prefix (measured: restores no-tool behaviour).
  2. Plan closing-shape hint in the system prompt (measured: 4B 88% → 100% valid).
  3. Restrict the agentic path to the 9B (measured: 0% wrong plans).
  4. Drop plan frames — one call per turn, single-tool requests only.
  5. Parser tolerance: parse only the first frame's object and apply the multi-object rejection
     within a frame; treat a bare `<<END>>` with no opener as "no tool call"; strip a stray
     `<think>` / `</think>` before parsing.
  6. Mandatory full-plan confirmation card with per-step approval for destructive tools.
  7. Suggest-only mode: the assistant writes the plan as text and the user taps each step.

## Consequences

- Nothing under `native/` changes and the Bonsai Bridge C ABI is untouched, so the stock-path to
  fork-path swap stays a submodule pointer change and neither
  `native/ios/build-llama-xcframework.sh` nor the prebuilt-archive relink is triggered by this work.
- This deviates from the spec's literal `assistantPrefix = "<<TOOL>>\n"`. The measurement is the
  reason, and the deviation is recorded here so the next reader does not "fix" it back.
- We give up guaranteed-valid tool JSON. Correctness is carried by the strict parser, the span
  extraction rung, the single repair turn, argument validation against each tool's declared shape,
  and the confirmation card — none of which can repair a well-formed-but-wrong plan.
- The 2B does not get the agentic planning path, which is a visible product constraint on the
  smallest catalog entry rather than a bug.
- Model gating must be enforced in code where the agent path is entered, not only documented.
- **Left open, because the measurement does not settle it:** device latency — the six-turn cap is
  bounded by latency rather than tokens and must be re-measured on the target device before it is
  fixed; whether the closing-shape hint should also be applied to the 9B, where it measured neutral;
  one-call-per-turn planning; a second repair turn; behaviour with a memory block or a non-empty plan
  state block in the system prompt; the end-to-end effect of the fallback-5 parser tolerances; and
  the placeholder and argument-shape syntax, which the spec writes as
  `{{step:<index>.<jsonPointer>}}` while the spike assumed `$stepN.field` — the spike observed
  placeholder paths the catalogue never promised, so placeholder resolution must be validated against
  the real result payload.

## Alternatives considered

- **Prefilling the opener as the assistant prefix (spec-literal).** Rejected: measured — 100% bogus
  tool calls on no-tool requests for the 4B and the 9B, because the prefilled frame makes "no tool
  needed" unexpressible.
- **GBNF, JSON-schema-constrained sampling, or any grammar-constrained decoding.** Rejected: it
  requires changing the Bonsai Bridge C ABI and forces the manual iOS prebuilt-archive rebuild and
  relink; it also constrains syntax only and would not have addressed the dominant residual risk,
  well-formed-but-wrong plans.
- **A second repair turn.** Rejected: repair rescued 0–50% of failures, and the 4B re-emitted a
  byte-identical malformed payload, so a second turn under greedy decoding would reproduce it.
- **One tool call per Agent Turn as the default planning shape.** Rejected as the default: the
  residual failures were brace slips rather than comprehension failures, so decomposing would not fix
  them and would multiply Agent Turns. Retained as fallback 4.
- **Enabling the agentic path on the 2B.** Rejected: it produced no correct three-step plan in any
  variant, never used a placeholder, and its repair turns converted visible parse failures into
  silent wrong plans.

## References

- `.scratch/agentic-assistant/spike-01-tool-call-reliability.md` (ticket 01 measurement record)
- `.scratch/spike/results/{2B,4B,9B}/` (raw completions and scored JSON)
- `docs/specs/agentic-assistant.md` — "The tool-call JSON protocol", "Parsing and the repair ladder"
- `native/bridge/bonsai_bridge.h`
- `shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlmEngine.kt`,
  `shared/src/commonMain/kotlin/com/bonsai/chat/thinking/ReasoningLevel.kt`
