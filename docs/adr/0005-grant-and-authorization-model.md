# 0005 — Grant and authorization model

**Status:** Accepted
**Date:** 2026-12-18

## Context

- The requirements say only "request confirmation where required". That does not say which tools
  require it, whether an authorization is per-action or standing, how long it lasts, how it is
  revoked, or how a scheduled automation uses an authorization made hours earlier.
- Two different things are both called permission: this app's own authorization to perform a tool
  call, and the operating system's consent to touch a system store. A standing grant does not create
  a calendar permission, and a granted calendar permission does not waive a confirmation.
- The tools this build adds act on other people's data — a contact's number, a message's text, a
  destination, an event title — so an approval must be of a concrete action, not of a paraphrase.
- A schedule created today can fire weeks later, long after the moment the user approved anything.
- The spike found that well-formed-but-wrong plans are the dominant residual risk of the protocol
  (see `docs/adr/0001-prompt-level-tool-call-protocol.md`), so the confirmation surface is a primary
  control rather than a secondary net.
- Voice approval exists in this app, and a misheard "no" must never become a yes.

## Decision

We will authorize every tool call through an explicit, time-bounded Grant created only by a user
action, separate from and never substituted by an OS permission.

- **Grant record.** Identifier, tool name, optional scope (a contact identifier, a calendar
  identifier, a destination string, or null for "any argument"), mode, creation time, expiry time,
  revocation time, and source (`USER_TURN`, `USER_SETTINGS`, `NOTIFICATION_ACTION`).
- **Per-tool confirmation policy.**

  | Policy | Tools | Behaviour |
  |---|---|---|
  | `NEVER` | `contacts.lookup`, `calendar.list`, `maps.search`, `schedule.create`, `schedule.cancel` | Runs without asking; nothing externally visible changes, or the change is to this app's own store. |
  | `ALWAYS` | `calendar.create`, `calendar.update`, `calendar.delete` | Asks on every invocation unless a matching standing grant exists. |
  | `GRANTABLE` | `phone.dial`, `whatsapp.open_chat`, `maps.navigate` | Asks once; the user may approve once or approve standing. |

- **Once or standing, never implicit.** *Once* covers exactly this step of this plan and is consumed
  when the step settles. *Standing* covers the tool, optionally scoped, until it expires or is
  revoked: default expiry 30 days from creation, hard maximum 90 days, expiry never extended
  silently, renewal an explicit user action.
- **Revocation.** Every grant is listed on a permissions screen with tool, scope, mode, creation and
  expiry, and a Revoke action. Revocation takes effect immediately: an undispatched step re-checks its
  grant and returns to `AWAITING_GRANT`, and every schedule that depended on it downgrades to
  `REMINDER` mode on its next fire.
- **Schedules re-validate at fire time.** A schedule stores the identifier of the grant it was created
  under. At fire time the scheduler checks that the grant exists, is not revoked, has not expired, and
  still covers the tool and scope of each step. If any check fails, that occurrence degrades to
  reminder mode and the downgrade is reported. Automation is never a way to spend an authorization
  the user no longer holds.
- **Grant versus OS permission.** Both are required where a tool needs both, and neither substitutes
  for the other. Runtime permissions are requested at the moment a tool first needs them — never at
  startup and never as a side effect of enabling the assistant — and a denial becomes
  `PERMISSION_DENIED` with a shortcut to system settings.
- **Only a user creates a grant.** Never the model, never a plan, never a schedule. The source is
  recorded.
- **The confirmation card shows resolved arguments** — the contact's display name and number, the
  message text verbatim, the destination, the event title and start — and offers Approve once,
  Approve always for this tool, and Deny. Deny abandons the step with outcome `SKIPPED` and reason
  `USER_DENIED`; the plan continues only if the step was optional.
- **Spoken approval is deterministic.** "yes", "approve", "go ahead", "do it" and "نعم", "موافق",
  "تفضل", "افعل" approve once; "always" and "دائماً" approve standing; "no", "cancel", "don't" and
  "لا", "ألغِ", "لا تفعل" deny. The model is never asked to interpret an approval.
- **Confirmations can be switched off, but not silently.** With `agentConfirmationsEnabled = false`,
  only tools holding an existing standing grant may run; every other externally visible tool is
  refused rather than silently allowed.

## Consequences

- This constrains `agent/store`'s grant store (`agent/grants.json`, per
  `docs/adr/0002-agent-on-disk-layout-and-in-memory-index.md`), the orchestrator's dispatch gate, the
  confirmation card and permissions screen, the notification-action entry points, and the voice
  approval path.
- Every externally visible tool asks at least once, so a user who never opens the permissions screen
  is still safe by default; the cost is that a repeated routine asks repeatedly unless the user
  chooses standing.
- Standing grants expire on their own, so a schedule can legitimately degrade to a reminder weeks
  after it was created. That is intended, and it must be reported rather than hidden.
- A grant model adds a screen and a concept to a chat app; the switch copy and the confirmation card
  carry the whole explanation, because there is no other place the user meets it.
- Approving once consumes the grant at settle time, so a step that crashes in the dispatch window
  leaves an `UNKNOWN` outcome that the user must decide — the grant does not silently authorise a
  retry.
- **Left open:** the spec names scope kinds (contact identifier, calendar identifier, destination
  string, null) but does not define how a destination-string scope is normalised or matched against
  a resolved argument, and it does not say whether a standing grant survives a plan being cancelled
  and re-created. Both remain undecided and must be settled before scope matching is implemented.

## Alternatives considered

- **Treating OS permissions as the authorization model.** Rejected: a granted calendar permission
  would let the assistant write without asking, and a standing grant would be read as consent to
  touch a system store; the two answer different questions.
- **Implicit or permanent grants.** Rejected: a one-off must not become permanent, and an
  authorization granted months ago must not silently persist.
- **Grants created by the model, by a plan, or by a schedule.** Rejected: an authorization is a user
  act; anything else makes consent unfalsifiable.
- **A single "always allow everything" switch.** Rejected: it collapses per-tool scope, expiry and
  revocation into one irreversible setting.
- **Letting a schedule spend a lapsed grant.** Rejected: automation would become a licence to act
  without consent.
- **Asking the model to interpret a spoken approval.** Rejected: a misheard "no" must not become a
  yes, and deterministic matching in both languages is cheap.

## References

- `docs/specs/agentic-assistant.md` — "Authorization and grants", "Verifiability, per tool",
  "Scheduling and background execution", "Voice interaction", "Settings additions"
- `shared/src/commonMain/kotlin/com/bonsai/chat/agent/tools/Tool.kt` (`ConfirmationPolicy`)
- `shared/src/commonMain/kotlin/com/bonsai/chat/agent/AgentGate.kt` (the opt-in gate every agent
  entry point passes through)
- `docs/adr/0001-prompt-level-tool-call-protocol.md` (why the confirmation card carries heavy weight)
- `docs/adr/0003-background-execution-policy.md` (the automation gate that re-validates a grant)
