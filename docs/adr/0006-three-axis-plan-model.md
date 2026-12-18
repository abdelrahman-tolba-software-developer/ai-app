# 0006 — Three-axis plan model: Plan Status, Step Phase, Step Outcome

**Status:** Accepted
**Date:** 2026-12-18

## Context

- The requirements give one plan status enum (`pending → running → waiting_for_user → completed /
  failed / cancelled`) and separately demand that the assistant distinguish *prepared*, *launched*,
  *completed* and *verified*. These answer different questions — where the workflow is in its
  lifecycle, versus what is actually known about a side effect — and one enum cannot carry both.
- Most of this build's tools are intent hand-offs. Opening a WhatsApp chat returns nothing; starting
  Maps navigation returns nothing; opening the dialler says nothing about whether a call was placed.
  Only the calendar tools can be read back.
- A process can die between the platform call and the settle write. No ordering removes that window;
  it can only be handled honestly.
- The app already has an honesty contract: ToolStep chips name the work that actually ran, the RAG
  Augmentor degrades to a notice instead of failing a turn, and a corrupt file never crashes a screen.
- The engine has a single inference permit, so an extra summarising turn is a real cost, not a
  rounding error.
- The spike measured that well-formed-but-wrong plans are the dominant residual risk of the protocol,
  which makes an accurate per-step account of what happened the user's main audit surface.

## Decision

We will model a Plan on three orthogonal axes and generate every user-facing claim about what happened
from stored receipts rather than from the model.

- **Plan Status** — the plan-level lifecycle value, preserved verbatim from the requirements:
  `PENDING`, `RUNNING`, `WAITING_FOR_USER`, `COMPLETED`, `FAILED`, `CANCELLED`.
- **Step Phase** — where a step is in its execution lifecycle:
  `PENDING`, `AWAITING_GRANT`, `DISPATCHED`, `SETTLED`, `ABANDONED`.
- **Step Outcome** — what is actually known about a step's side effect:
  `PREPARED`, `LAUNCHED`, `COMPLETED`, `VERIFIED`, `UNVERIFIABLE`, `FAILED`, `UNKNOWN`, `SKIPPED`.
- **Phase machine.** `PENDING` goes to `DISPATCHED` when a grant is present, or to `AWAITING_GRANT`
  and then to `DISPATCHED` on approval, or to `ABANDONED` on denial, cancellation or skip.
  `DISPATCHED` goes to `SETTLED` when a result is recorded, or — on resume after a process death — to
  `SETTLED` with outcome `UNKNOWN`. `ABANDONED` is terminal and always carries outcome `SKIPPED` with
  a reason; `SETTLED` is terminal and always carries a non-null outcome. A step is never left
  `DISPATCHED` across a process restart.
- **Plan Status is a pure function** of the steps plus two flags, so it is unit-testable without the
  orchestrator: `CANCELLED` when the cancel flag is set; `WAITING_FOR_USER` when a waiting reason is
  present; `RUNNING` when any step is `DISPATCHED`; `FAILED` when a non-optional step settled `FAILED`
  or `UNKNOWN`; `COMPLETED` when every step is `SETTLED` or `ABANDONED` and no non-optional step
  failed; `PENDING` otherwise.
- **Verifiability is a per-tool property.** A tool that cannot be read back settles `LAUNCHED` with
  outcome `UNVERIFIABLE` and the sentence says the action was opened and that the assistant cannot
  tell what happened next. It never upgrades to `COMPLETED`, and the word "sent" never appears for
  such a tool. `calendar.create`, `calendar.update` and `calendar.delete` re-query by event reference
  and can reach `VERIFIED`; `phone.dial`, `whatsapp.open_chat`, `maps.search`, `maps.navigate` and
  `notify.post` cannot.
- **Reports come from receipts.** The sentence for each step is a pure function of
  `(toolName, outcome, failureKind)`, asserted by test so that no unverifiable external tool can
  produce a claim of completed effect. There is deliberately **no final summarising Agent Turn**.
- **Unknown is the user's decision.** A step in the crash window settles `UNKNOWN`, the plan parks at
  `WAITING_FOR_USER` / `AWAITING_UNKNOWN_DECISION`, and the user chooses: treat as done (record
  `LAUNCHED` + `UNVERIFIABLE`), run again (a new step with a new idempotency key), or drop it.

## Consequences

- This constrains the plan and step types in `agent/`, the orchestrator, the receipt store, the
  outcome-phrase function, and the plan card that renders phase and outcome through the existing
  ToolStep chip idiom (`ui/chat/ToolStepChips.kt`) rather than a new visual vocabulary.
- A plan whose steps all launched and none could be verified is `COMPLETED`, and the report says so.
  Status describes the workflow; outcomes describe the truth. That is the point of the split, and it
  is the property most likely to be "simplified" away by a later reader.
- Reports are less fluent than a model-written summary. That is the accepted cost of removing the
  hallucination surface for side-effect claims and of saving one pass through the single inference
  permit.
- `UNKNOWN` forces a user decision, so an interrupted plan can block until the user answers. The
  notification actions — Mark as done, Run again, Cancel plan — exist so that decision does not
  require opening a chat turn.
- Three axes mean three things to persist, render and test. The pure status function and the phrase
  function are what keep that affordable: both are testable in commonTest without the orchestrator.
- **Left open:** the spec does not fix the exact report wording for a step that settled `COMPLETED`
  because a read-back was attempted and failed, beyond the canonical example, nor whether an
  `UNKNOWN` step that the user marks as done should later be re-offered for verification when the
  target system becomes readable. Both remain undecided.

## Alternatives considered

- **One combined status enum** covering lifecycle and verification. Rejected: it cannot express
  launched-but-unverified, so it forces either lying ("sent") or under-reporting.
- **Letting the model narrate the completion report.** Rejected: the claims would be unverifiable, and
  the turn would spend the engine's single permit on prose that receipts already determine.
- **Upgrading an unverified step to `COMPLETED` after a timeout.** Rejected: it silently asserts an
  effect that may not have landed.
- **Automatically retrying a step whose outcome is `UNKNOWN`.** Rejected: a retry could send a second
  message or place a second call; a deliberate "run it again" creates a new step with a new
  idempotency key instead.
- **Treating `LAUNCHED` as success for reporting purposes.** Rejected: the hand-off is the only thing
  observed, and the report must say exactly that.

## References

- `docs/specs/agentic-assistant.md` — "Plan shape, phase, outcome and status", "Verifiability, per
  tool", "Honest reporting", "Idempotency, write-ahead receipts and the crash window"
- `shared/src/commonMain/kotlin/com/bonsai/chat/ui/chat/ToolStepChips.kt` (the chip idiom the plan
  card reuses)
- `docs/adr/0001-prompt-level-tool-call-protocol.md` (the measured plan-correctness risk)
- `docs/adr/0002-agent-on-disk-layout-and-in-memory-index.md` (where phases and outcomes are stored)
- `docs/adr/0005-grant-and-authorization-model.md` (`AWAITING_GRANT` and the once/standing grant)
