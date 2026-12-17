# Agentic Assistant

## Problem Statement

Today the app is a single-turn chat shell over an on-device model. The Model Catalog and Model
Downloader put weights on the device, the `LlmEngine` seam runs exactly one inference at a time,
the RAG Augmentor optionally injects web excerpts, and `ChatViewModel` turns one typed or spoken
message into one streamed answer that is persisted as a conversation. Its honesty is deliberate:
ToolStep chips name the work that actually ran, the RAG Augmentor degrades to a notice instead of
failing a turn, and a corrupt file never crashes a screen.

The requirements ask for a categorically different product: an assistant that operates the phone
(calls, WhatsApp, Maps, calendar), runs multi-step workflows that survive interruption, remembers
facts across conversations, and keeps working when the app is closed. Read literally, those
requirements contain ten conflicts an implementer cannot resolve alone:

1. **Two status axes are conflated.** The requirements give a plan status enum
   (`pending → running → waiting_for_user → completed / failed / cancelled`) and separately demand
   that the assistant distinguish *prepared*, *launched*, *completed* and *verified*. These answer
   different questions — "where is the workflow in its lifecycle" versus "what is actually known
   about this side effect" — and one enum cannot carry both.
2. **"Verify the outcome" is impossible for intent-based integrations.** Opening a WhatsApp chat
   returns nothing; starting Maps navigation returns nothing. A specification that promises
   verification without saying what verification means per tool produces an assistant that lies.
3. **Personal WhatsApp has no sanctioned send API.** "Send messages through supported integrations"
   and "report whether a message was actually sent" cannot both hold. Attachments and voice
   messages are not reachable at all.
4. **No context budget exists, but the engine's context is small and unforgiving.** A prompt at or
   over the context window fails hard. Adding a tool catalogue, a memory block, a plan state block
   and history to one prompt without a budget breaks generation.
5. **"Do not execute duplicate actions after a crash or retry" has no mechanism.** Without an
   idempotency key and a record written *before* the side effect, a crash between firing an intent
   and recording its result is indistinguishable from a crash before the intent.
6. **The authorization model is vague.** "Request confirmation where required" does not say which
   tools require it, whether a grant is per-action or standing, how long it lasts, how it is
   revoked, or how a scheduled automation uses a grant made hours earlier.
7. **Background execution ignores platform reality.** Exact-alarm and notification permissions,
   background-activity-start restrictions, and the cost and kill-risk of cold-loading a
   multi-gigabyte model inside a background worker are all unaddressed.
8. **The acceptance criteria are prose.** Scenarios A–G cannot be failed by a build.
9. **Terminology drifts.** Task / step / plan / reminder / scheduled task / agent workflow, and
   memory / context / interaction history, are used interchangeably, so no two readers build the
   same thing.
10. **The engine has a single inference permit.** A background plan step and a foreground chat turn
    queue behind each other, and `cancel()` hits one shared native handle. The requirements say
    nothing about which one wins.

This specification resolves all ten. Five decisions were already settled by the product owner and
are fixed constraints throughout: tool calling is a **prompt-level JSON protocol** with **no change
to the Bonsai Bridge C ABI**; **Android and iOS have full parity** behind `expect`/`actual` seams;
**persistence is JSON over Okio `FileSystem`** with constructor-injected `(fs, rootDir)`, atomic
writes and an in-memory index, and **no SQLDelight or Room**; **automatic LLM-driven memory
extraction is out of scope**, so memory is saved and forgotten only by deterministic parsing; and
**the agent layer is opt-in and defaults to off**, so the app ships as a plain chat app and no tool
catalogue, memory block, plan execution or agent scheduling exists until the user turns it on.

## Solution

An agent layer built entirely in the shared module's common source set, wired into `AppGraph` by
hand like every other service, and reaching the two operating systems only through `expect`/
`actual` seams in the existing style.

Six pieces carry the design:

- **A `Tool` interface and a Tool Registry.** Each capability is a small object declaring its name,
  its argument shape, whether it has a side effect, whether it needs confirmation, whether it is
  safe to retry, and whether it may run in the background. Real implementations delegate to an
  `expect` platform-integration factory; tests use hand-written fakes. This mirrors how
  `SearchProvider` already works: a tiny interface, a real implementation, a no-op implementation
  and graceful degradation.
- **A prompt-level tool-call protocol.** The model emits one strict JSON block delimited by a
  sentinel that the engine already supports as a stop tag and an assistant prefix. Kotlin parses
  it, validates it against the tool's declared argument shape, and runs a bounded deterministic
  repair ladder. Nothing about the native bridge changes.
- **A durable Plan with three separate axes.** Plan status answers "where is the workflow"; step
  phase answers "has this step been dispatched"; step outcome answers "what is actually known about
  this side effect", including an explicit *unverifiable* and an explicit *unknown*. A plan store
  and an action-receipt store persist both, atomically, with an in-memory index.
- **Two deterministic pre-model parsers.** Memory commands ("remember…", "forget…") and plan
  commands ("continue", "what's left?", "did you send it?", "cancel the rest", "the second one") are
  resolved by anchored pattern matching against persisted records, with no inference at all. Both
  parsers cover English and Arabic at full parity: every intent each parser recognises in English has
  an Arabic counterpart with the same precedence, the same refusal behaviour and the same tests.
  Every user-facing claim about what happened is generated from receipts, never by the model.
- **An honest boundary on background work.** Anything that opens another application is
  foreground-only on both platforms, and a scheduled automation never cold-loads the model. A
  schedule that cannot honour those rules degrades to a reminder with a "Run now" action instead
  of silently doing less than it promised.
- **An opt-in gate that is off by default.** The whole agent surface — the tool catalogue, the
  memory block, the plan state block, the parsers, the orchestrator and the scheduler — is reached
  only when the user has turned the assistant on in settings. Off is not a degraded agent: no tool
  schema is rendered into a prompt, no memory block is assembled, no plan is created or executed, no
  agent action is scheduled, and the turn path is exactly the plain chat path the app has today.

A single Inference Arbiter owns the engine's one permit and gives the foreground priority over
background plan work, so the existing single-decode invariant is preserved rather than worked
around.

## User Stories

1. As a user, I want the assistant to save a fact when I say "remember that Ahmed is my manager", so that I never have to repeat it.
2. As a user, I want "don't forget that I prefer WhatsApp" to be stored as a preference, so that later requests use it without me restating it.
3. As a user, I want "save this address" to store a location, so that "navigate home" can resolve without a lookup.
4. As a user, I want "remember this task for next Monday" to store a task with its due date, so that it can surface on the briefing screen.
5. As a user, I want "forget what I told you about my manager" to remove exactly that memory and nothing else, so that a forget command never deletes more than I asked.
6. As a user, I want to be told when a forget command matches several memories and to choose which one goes, so that a vague instruction never destroys the wrong thing.
7. As a user, I want to be told when a forget command matches nothing, so that I am not left believing something was erased when it was not.
8. As a user, I want a corrected fact to supersede the old one rather than sit beside it, so that retrieval never returns both versions.
9. As a user, I want the assistant to refuse to store something it cannot parse as an explicit instruction, so that nothing is saved on a guess.
10. As a user, I want to see every stored memory grouped by category, so that I know what the assistant believes about me.
11. As a user, I want to edit a memory's text, category and importance, so that a badly worded save can be fixed in place.
12. As a user, I want to delete a single memory from the inspector, so that I can remove one fact without wiping the rest.
13. As a user, I want to export all memories to a file on my device, so that my data is never trapped inside the app.
14. As a user, I want deleted memories to stay recoverable for thirty days before being purged, so that an accidental delete is not permanent.
15. As a privacy-conscious user, I want to see whether each memory came from something I said explicitly or from a correction, so that I can tell a stated fact from an assumption.
16. As a privacy-conscious user, I want the assistant never to store a memory silently from an ordinary conversational remark, so that nothing about me is recorded that I did not ask to record.
17. As a privacy-conscious user, I want credentials and tokens kept out of conversation logs and out of memory, so that a secret I paste into chat is not persisted as a fact about me.
18. As a user, I want "call Ahmed" to look Ahmed up in my contacts and ask me before it starts the call, so that the assistant never dials the wrong person.
19. As a user, I want the assistant to show me the candidates when a name matches several contacts and let me pick by number or by name, so that ambiguity is resolved by me and not by the model.
20. As a user, I want the assistant to open the dialler with the number filled in by default, so that I press call myself and no permission is needed for a call I did not consciously place.
21. As a user, I want the option of granting standing permission to place calls directly, so that a repeated routine does not ask me every time.
22. As a user, I want the assistant to open a WhatsApp chat with my message prefilled, so that I can review and send it myself.
23. As a user, I want the assistant to say plainly that it opened WhatsApp and cannot tell whether the message was sent, so that I am never told a message went out when it may not have.
24. As a user, I want the assistant to refuse a WhatsApp attachment or voice message with an honest explanation, so that it never pretends to a capability it lacks.
25. As a user, I want the assistant to tell me when WhatsApp is not installed rather than failing silently, so that I know why nothing happened.
26. As a user, I want the assistant to keep the rest of my plan alive while WhatsApp is on screen, so that switching apps does not lose the workflow.
27. As a user, I want the assistant to search for a place in Maps and show it to me without asking, so that a read-only lookup is not slowed by a confirmation prompt.
28. As a user, I want navigation to start only after I confirm the destination, so that the assistant never begins routing me somewhere I did not choose.
29. As a user, I want "navigate home" to resolve from a saved location memory, so that I do not have to type an address.
30. As a user, I want the assistant to create a calendar event after checking that a date, a time and a title are all present, so that it asks me for what is missing instead of inventing it.
31. As a user, I want the assistant to report a created calendar event as verified only after re-reading it from the calendar, so that "done" means the event really exists.
32. As a user, I want to be able to modify or cancel an event the assistant created, so that a mistake is correctable without opening the calendar app myself.
33. As a user, I want recurring events supported, so that a weekly stand-up does not have to be re-entered every week.
34. As a user, I want the assistant to answer "what's on my calendar tomorrow" from my device calendar, so that my schedule is available without a network.
35. As a user, I want a multi-app request handled as one ordered plan I can see, so that I know what the assistant intends before it starts.
36. As a user, I want every step of a plan shown with what actually happened to it, so that I can audit the run rather than trust a summary.
37. As a user, I want the plan to keep its objective and its settled steps when the app is killed mid-workflow, so that reopening the app resumes rather than restarts.
38. As a user, I want an interrupted step to be reported as unknown rather than retried, so that the assistant never sends a second message or places a second call after a crash.
39. As a user, I want to be asked what to do about a step whose outcome is unknown, so that I decide whether it happened.
40. As a user, I want to say "continue what you were doing" and have the plan resume from the first unsettled step, so that recovery needs no retyping.
41. As a user, I want to ask "what steps are left" and get an answer read from the persisted plan, so that the reply does not depend on what is still in the chat window.
42. As a user, I want to ask "did you send the message" and get an answer derived from the recorded outcome, so that the assistant never infers a send from my own wording.
43. As a user, I want to say "cancel the remaining steps" and have settled work left alone while pending work is dropped, so that cancellation never undoes what already happened.
44. As a user, I want to skip a single step without killing the plan, so that one unwanted action does not cost me the rest of the workflow.
45. As a user, I want a step that fails to stop the plan unless I marked it optional, so that a failure is visible rather than papered over.
46. As a user, I want a step that times out on an action that cannot be retried safely to be treated as unknown rather than failed, so that the assistant does not assume the effect did not land.
47. As a user, I want the assistant to explain a failure in plain words instead of an internal error string, so that I know whether to retry, fix a permission, or give up.
48. As a user, I want to ask for a plan to be re-planned after a failure, bounded to a small number of attempts, so that a wrong plan cannot loop forever.
49. As a user, I want "remind me tomorrow at 10 AM to call Ahmed" to create a reminder that fires with the app closed, so that I do not have to keep the app open to be reminded.
50. As a user, I want a recurring reminder such as "every Sunday, review my tasks" to repeat without me re-entering it, so that routines run themselves.
51. As a user, I want a reminder to survive a device restart, so that a reboot does not silently delete my schedule.
52. As a user, I want a missed reminder to be surfaced once when I next open the app rather than fired late, so that an automation does not act on stale timing.
53. As a user, I want to snooze a reminder from its notification, so that I can defer without opening the app.
54. As a user, I want to run a scheduled task straight from its notification, so that a reminder can become an action in one tap.
55. As a user, I want a scheduled automation to run only the actions I had already authorised, and to fall back to a reminder when that authorisation has lapsed, so that a schedule never becomes a licence to act without consent.
56. As a user, I want to see every scheduled item and cancel or change it, so that the assistant's future actions are always inspectable.
57. As a user, I want to be told that Android reminders are scheduled inexactly and may arrive up to about fifteen minutes late, and longer while the device is dozing, so that imprecision is disclosed rather than surprising.
58. As a user, I want to see every permission the assistant holds and revoke any of them at any time, so that consent is a switch I control rather than a one-time prompt.
59. As a user, I want a standing permission to expire on its own, so that an authorisation I granted months ago does not silently persist.
60. As a user, I want the confirmation prompt to show the exact recipient, number, message text and destination, so that I approve a concrete action rather than a paraphrase.
61. As a user, I want to approve one action without granting a standing permission, so that a one-off does not become permanent.
62. As a user, I want the assistant to refuse to act on a tool it has no permission for rather than degrade quietly, so that a missing permission is reported as a missing permission.
63. As a user, I want a local history of every action the assistant attempted, with its outcome, so that I can reconstruct what happened on a day I was not watching.
64. As a user, I want memory retrieval, planning and phone actions to work with no network, so that the assistant is useful on a plane or with data off.
65. As a user, I want the assistant to say when an action needs the network and cannot proceed, so that offline behaviour is explained rather than mistaken for a bug.
66. As a user, I want a chat turn I start to take priority over background plan work, so that the app never feels frozen because a plan step is thinking.
67. As a user, I want pressing Stop to cancel my own turn and never a plan step that is already acting, so that stopping a reply cannot leave an action half-recorded.
68. As a user, I want to ask the assistant what it is working on while it works, so that a long plan is not a black box.
69. As a user who speaks rather than types, I want plan status and confirmation prompts to be readable aloud and answerable by voice, so that the agent layer is usable without the keyboard.
70. As a user who speaks rather than types, I want the assistant never to open another application while the microphone is open, so that a dictation session is not interrupted by an app switch.
71. As a user, I want plan progress to appear on the briefing screen alongside downloads and conversations, so that pending decisions are visible without opening chat.
72. As a user, I want a plan that needs an app switch to wait for me rather than fail in the background, so that the assistant is honest about what it cannot do unattended.
73. As a user, I want the app to behave as the plain chat app it is today until I turn the assistant on, so that nothing acts on my behalf, reads my data or writes to my phone before I have asked for it.
74. As a user, I want to turn the assistant on from settings and see plainly what it adds — tools, memory, plans and scheduling — so that opting in is a deliberate act rather than a default I have to discover.
75. As a user, I want turning the assistant off to remove tool schemas and the memory block from every prompt, stop plan execution and stop scheduling agent actions, so that off means off and not "quieter".
76. As a user, I want a turn I send while the assistant is off to be answered as ordinary chat, with a single honest line telling me the assistant exists and how to enable it, so that I never mistake a plain answer for an agentic one.
77. As a user, I want a plan, a memory item or a schedule that already exists to be left untouched when I turn the assistant off, and to be inspectable again when I turn it back on, so that opting out never destroys my data.
78. As a user who writes in Arabic, I want to save, forget and inspect memories with Arabic instructions, so that memory works in my language exactly as it does in English.
79. As a user who writes in Arabic, I want to continue, query, cancel, skip and disambiguate plans with Arabic instructions, so that plan control works in my language exactly as it does in English.
80. As a user who writes in Arabic, I want an unrecognised instruction to be refused in my language just as it is in English, so that a refusal is never language-specific.
81. As an iOS user, I want "what's on my calendar tomorrow" answered from my device calendar, so that calendar reading works on my iPhone exactly as it does on Android.
82. As an Android user, I want every reminder I create to be armed without asking me for the exact-alarm permission, and to be told the timing tolerance up front, so that scheduling never depends on a permission I did not choose to grant.
83. As an Android user, I want exact timing only when I have explicitly granted the exact-alarm permission myself in system settings, so that precision is my choice and never the app's assumption.

## Implementation Decisions

### Terminology

One term per concept, used verbatim. Existing glossary vocabulary is reused unchanged: AppGraph,
Model Catalog, Model Downloader, RAG Augmentor, Stream Partitioner, Thinking Mode, Reasoning Level,
ToolStep, Bonsai Bridge, Stock Path, Fork Path. The following terms are new and must be added to the
glossary in the change that introduces them.

| New term | Meaning |
|---|---|
| **Plan** | One durable unit of multi-step work created from one user objective. Replaces "task", "agent workflow", "multi-step task". |
| **Plan Step** | One tool invocation inside a Plan, with its own arguments, phase and outcome. Replaces "task step". |
| **Step Phase** | Where a step is in its execution lifecycle. Orthogonal to outcome. |
| **Step Outcome** | What is actually known about a step's side effect. Orthogonal to phase and to plan status. |
| **Plan Status** | The plan-level lifecycle value required by the requirements: `PENDING`, `RUNNING`, `WAITING_FOR_USER`, `COMPLETED`, `FAILED`, `CANCELLED`. |
| **Tool** | One capability the assistant can invoke, declared by a small interface. |
| **Tool Registry** | The immutable map of tool name to Tool that the orchestrator validates against. |
| **Tool Call** | The JSON object the model emits to request one tool invocation. |
| **Agent Turn** | One inference call made by the orchestrator. Distinct from a chat turn. |
| **Orchestrator** | The component that plans, dispatches, resumes and reports on Plans. |
| **Action Receipt** | The write-ahead record of one step attempt, keyed by its idempotency key. |
| **Idempotency Key** | The stable hash that identifies one step attempt across crashes and retries. |
| **Grant** | A user authorisation for a tool, optionally scoped and always time-bounded. |
| **Memory Item** | One stored fact about the user, with a category, a provenance and an importance. Replaces "memory" used loosely. |
| **Memory Store** | The persistent collection of Memory Items and the retrieval over it. |
| **Memory Command** | A deterministic parse of an explicit save, forget or inspect instruction. |
| **Plan Command** | A deterministic parse of a continue, status, cancel, skip or disambiguation instruction. |
| **Context Budget** | The fixed allocation of the model's context window across prompt blocks. |
| **Context Assembler** | The component that builds a prompt within the Context Budget. |
| **Inference Arbiter** | The owner of the engine's single inference permit and of foreground/background priority. |
| **Schedule** | A persisted future trigger, in `REMINDER` or `AUTOMATION` mode. Replaces "reminder" and "scheduled task" as one concept. |
| **Action Log** | The append-only local history of attempted actions and their outcomes. Replaces "interaction history". |
| **Verifiability** | A per-tool property stating whether its effect can be read back from the target system. |

### Modules built and modified

New packages in the shared module's common source set: `agent` (orchestrator, plan and step types,
context assembler, inference arbiter, outcome phrases), `agent.tools` (the `Tool` interface, the
registry, the tool implementations), `agent.store` (plan store, receipt store, action log, grant
store, schedule store), `agent.memory` (memory item, store, command parser, retriever),
`agent.protocol` (tool-call serialisation, parser, repair ladder), `agent.parse` (plan command
parser), and `agent.platform` (the `expect` integration, notification and scheduler seams).

Modified, not replaced: `AppGraph` gains the new services as `lateinit` properties constructed in
`init()` in dependency order, and gains an `agentEnabled` switch alongside `setSearchEnabled`;
`ChatViewModel` gains a pre-turn hook that, **only when the gate is on**, runs the plan and memory
parsers and routes an actionable turn to the orchestrator, and its `stopGeneration()` goes through
the Inference Arbiter; `AppSettings` gains agent-related fields; `buildBriefing` and `BriefingAction`
gain plan and schedule rows; the shared UI gains a plan card, a confirmation card and a memory
inspector screen; the Android manifest and the iOS property list gain the permissions and usage
descriptions listed below; both platform entry points gain a notification-action entry point that
forwards a plan or schedule identifier into the shared layer.

**The opt-in gate.** Every agent entry point reads one value — `AppSettings.agentEnabled`, default
`false` — and returns the plain-chat path when it is false. The gate is checked at the first point
the agent surface is reached, in one place per entry point, so no path can bypass it: the pre-turn
hook in `ChatViewModel`, the Context Assembler (which renders neither the tool catalogue, nor the
memory block, nor the plan state block when the gate is off), the Orchestrator (which creates and
resumes nothing), the Schedule store and the platform schedulers (which arm no agent trigger), the
notification-action entry points (which resume nothing), and the briefing builder (which renders no
plan or schedule row). Turning the gate off never deletes a stored plan, memory item, receipt,
grant or schedule; the data stays on disk and becomes inspectable again when the gate is turned
back on. Turning the gate on mid-session takes effect on the next turn; nothing is preloaded and
no permission is requested as a side effect of enabling it.

Nothing under the native tree changes. The Bonsai Bridge C ABI is untouched, so the stock-path to
fork-path swap remains a submodule pointer change.

### The Tool seam

One interface in common code, in the style of `SearchProvider`: small, no platform types, real and
fake implementations, and failure expressed as a value rather than an exception.

```kotlin
// Encodes a decision: what a tool is allowed to do decides its confirmation,
// retry and background rules, and those rules are data rather than branches
// scattered across the orchestrator.
interface Tool {
    val name: String                    // "whatsapp.open_chat"
    val description: String             // one line, rendered into the catalogue
    val args: List<ToolArg>             // declared argument shape
    val sideEffect: SideEffect          // NONE | INTERNAL | EXTERNAL
    val confirmation: ConfirmationPolicy
    val retrySafety: RetrySafety        // IDEMPOTENT | NOT_IDEMPOTENT
    val backgroundCapable: Boolean      // false for anything that opens an app
    val timeoutMs: Long
    suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult
}

enum class SideEffect { NONE, INTERNAL, EXTERNAL }
enum class ConfirmationPolicy { NEVER, ALWAYS, GRANTABLE }
enum class RetrySafety { IDEMPOTENT, NOT_IDEMPOTENT }

data class ToolArg(val name: String, val type: ArgType, val required: Boolean, val description: String)
enum class ArgType { STRING, NUMBER, BOOLEAN, STRING_LIST }

data class ToolResult(
    val ok: Boolean,
    val payload: JsonObject,            // machine-readable result, may be referenced later
    val summary: String,                // one line for the plan state block
    val failure: FailureKind? = null,
)
```

`ToolContext` carries only what a tool legitimately needs: the plan id, the step id, the idempotency
key, the resolved results of earlier steps, a monotonic clock, and the platform integrations. It
never carries a platform context, an activity or a view controller.

`FailureKind` is a closed set the UI and the phrase generator both understand: `PERMISSION_DENIED`,
`APP_NOT_INSTALLED`, `NO_MATCH`, `AMBIGUOUS`, `MISSING_ARGUMENT`, `UNSUPPORTED_CAPABILITY`,
`NETWORK_REQUIRED`, `TIMEOUT`, `PLATFORM_ERROR`, `USER_DENIED`, `MALFORMED_TOOL_CALL`,
`MISSING_DEPENDENCY`, `CONTEXT_TOO_SMALL`, `MODEL_UNAVAILABLE`.

`sideEffect = NONE` tools are read-only. They are exempt from write-ahead receipts, idempotency keys
and confirmation, and they settle immediately with a payload. `INTERNAL` tools write only to this
app's own stores, are atomic by construction, and may be retried. `EXTERNAL` tools reach another
application or the operating system; they are never auto-retried and never run in the background.

The registry is an immutable `Map<String, Tool>` built once in `AppGraph` and validated at
construction: names must be unique, lower-snake-case, and namespaced (`domain.verb`). An unknown
tool name from the model is a repairable protocol error, never a crash.

### Platform integration seam

Tools do not touch platform APIs directly. One `expect fun platformIntegrations(): PlatformIntegrations`
returns an interface declared in common code, exactly as `platformTts()` and `platformStt()` already
do, with androidMain and iosMain actuals.

`PlatformIntegrations` declares: contact lookup returning candidate records (display name, phone
numbers, postal address), opening a dialler with a number and a direct-call flag, opening a WhatsApp
chat with a number and prefilled text, opening a maps search or navigation for a query, calendar
create/update/delete returning an event reference, calendar query by reference and by date range,
capability probes (is the target app installed, is the permission granted), and a request to open
the app's own notification-permission settings.

A second seam, `expect fun platformNotifier(): Notifier`, posts a notification with an identifier, a
title, a body and a list of actions, and cancels one by identifier. A third,
`expect fun platformScheduler(): PlatformScheduler`, arms and cancels a time trigger, reports
whether exact timing is available, and reports the timing mode actually used; its default arming
mode is inexact, so no caller has to ask for precision. All three have no-op implementations used
when a capability is absent, so a device without the target app degrades to a truthful failure
rather than an exception.

### The tool-call JSON protocol

An Agent Turn exists only when the opt-in gate is on. With the gate off there is no tool catalogue,
no frame instruction, no `assistantPrefix`, no `stopTags` override and no greedy-decoding override;
a turn is a plain chat turn with the Reasoning Level's own parameters and the ordinary system
prompt. Nothing in this section runs, and no parser below is reached.

The model is asked for exactly one tool call per Agent Turn, expressed as a single JSON object on
one line, framed by two sentinels that are chosen so they cannot collide with prose, JSON syntax or
the model's own chat-template markers:

- opener `<<TOOL>>`, followed by a newline;
- closer `<<END>>`.

The existing `TurnParams` already carries `stopTags` and `assistantPrefix`, which is the whole
mechanism. An Agent Turn uses fixed parameters that do **not** inherit from the Reasoning Level:

- `assistantPrefix` is the opener plus a newline, so the model never spends tokens producing the
  frame and cannot emit prose before the JSON;
- `stopTags` are `<<END>>` plus the template end-of-turn markers the Reasoning Level already uses;
- `temperature = 0.0`, `topP = 1.0`, `topK = 1`, `minP = 0`, `presencePenalty = 0`,
  `repeatPenalty = 1.0`, `repeatLastN = 64` — greedy decoding, because a tool call is a structured
  request and sampling only invents arguments;
- `maxTokens = 384`, and Thinking Mode is off for Agent Turns, so no token budget is spent on a
  chain of thought that the parser would have to discard.

The system prompt for an Agent Turn states, in order: the assistant's role; the exact output frame;
the rule that a request needing no tool must be answered normally with no frame; the tool catalogue;
the memory block; and the plan state block. The catalogue is rendered one tool per line as
`name(arg:type, arg:type) — description`, with required arguments first, because a compact line
costs a fraction of the tokens a JSON schema costs and the model only has to recognise names it has
already been shown.

A Tool Call object has exactly two keys: `name` (string) and `args` (object). For a planning turn the
model emits instead a single object with the key `steps`, whose value is an ordered array of
`{name, args, optional}` objects — the whole plan in one turn, so that a plan is durable and
inspectable before any side effect occurs. One tool call per turn is a hard rule: a payload
containing more than one top-level object is rejected rather than partially honoured.

### Parsing and the repair ladder

Parsing is deterministic and never guesses. The raw text after the assistant prefix is trimmed; a
markdown code fence is stripped if present (models emit them despite instructions); then:

1. **Strict parse.** Decode the whole payload with `kotlinx.serialization` into the expected shape.
   Success ends the ladder.
2. **Span extraction.** Scan for the first balanced `{ … }` span using a brace counter that
   respects string literals and backslash escapes, decode that span, and ignore anything after it.
   This recovers a call wrapped in a sentence or followed by trailing commentary.
3. **Repair turn.** One more Agent Turn with the same parameters, whose prompt contains the
   malformed payload verbatim, the parser's error, and the instruction to emit the corrected object
   only. Exactly one repair turn is allowed per Agent Turn.
4. **Failure.** The step settles with outcome `FAILED` and failure kind `MALFORMED_TOOL_CALL`. No
   side effect is ever attempted from unparsed output.

After a successful parse, arguments are validated against the tool's declared shape: unknown keys
are dropped and recorded as a warning; a required key that is missing, or a value of the wrong type,
is a validation error. A validation error gets one repair turn whose prompt names the specific key
and the expected type. If it still fails, the plan moves to `WAITING_FOR_USER` with reason
`AWAITING_CLARIFICATION` and the assistant asks the user for the missing value in plain words —
the model does not get to invent it.

An unknown tool name gets one repair turn listing the valid names. If it still fails, the plan fails
with `MALFORMED_TOOL_CALL`.

Bounded by construction: at most six Agent Turns per plan (one planning turn, at most two re-plan
turns, at most three repair or clarification turns). A plan that exhausts them fails with a message
saying the assistant could not work out how to proceed.

### Plan shape, phase, outcome and status

Three axes, each with one job. The shapes below encode decisions that prose cannot carry precisely.

```kotlin
// Encodes a decision: the requirements' status enum is preserved verbatim as the
// plan axis, while "prepared / launched / completed / verified" becomes a
// separate per-step outcome axis with explicit UNVERIFIABLE and UNKNOWN values.
enum class PlanStatus { PENDING, RUNNING, WAITING_FOR_USER, COMPLETED, FAILED, CANCELLED }

enum class StepPhase { PENDING, AWAITING_GRANT, DISPATCHED, SETTLED, ABANDONED }

enum class StepOutcome {
    PREPARED,      // arguments resolved and a payload built; nothing has left the app
    LAUNCHED,      // the platform accepted the hand-off; what happened next is unobserved
    COMPLETED,     // the target system returned success for the write
    VERIFIED,      // the effect was independently read back and matched
    UNVERIFIABLE,  // launched, and this platform offers no read-back at all
    FAILED,        // the integration reported an error
    UNKNOWN,       // the process died between dispatch and result; truth is not knowable
    SKIPPED,       // never attempted (cancelled, denied, precondition unmet)
}

enum class WaitingReason {
    AWAITING_CONFIRMATION,     // a grant is needed
    AWAITING_CLARIFICATION,    // a missing or ambiguous argument
    AWAITING_UNKNOWN_DECISION, // a step in the crash window
    AWAITING_FOREGROUND,       // a background trigger needs an app switch or a warm model
    AWAITING_NOTIFICATION_ACTION,
}
```

The step phase machine, with the only legal transitions:

```
PENDING ──grant present──▶ DISPATCHED ──result recorded──▶ SETTLED
   │                          │
   │                          └──process died──▶ (on resume) SETTLED with outcome UNKNOWN
   │
   └──no grant──▶ AWAITING_GRANT ──approved──▶ DISPATCHED
                        │
                        └──denied / cancelled / skipped──▶ ABANDONED (outcome SKIPPED)
```

`ABANDONED` is terminal and always carries outcome `SKIPPED` with a reason. `SETTLED` is terminal
and always carries a non-null outcome. A step is never left in `DISPATCHED` across a process
restart: resume converts it to `SETTLED` with outcome `UNKNOWN`.

Plan status is a pure function of the steps plus two flags, so it can be unit-tested without the
orchestrator:

- `CANCELLED` when the cancel flag is set.
- `WAITING_FOR_USER` when a waiting reason is present.
- `RUNNING` when any step is `DISPATCHED`.
- `FAILED` when a non-optional step settled `FAILED` or `UNKNOWN`.
- `COMPLETED` when every step is `SETTLED` or `ABANDONED` and no non-optional step failed.
- `PENDING` otherwise.

Note what this makes impossible: a plan whose steps all launched but none could be verified is
`COMPLETED`, and the *report* says so. Status describes the workflow; outcomes describe the truth.

### Verifiability, per tool

The rule for the unverifiable case: **a tool that cannot be read back settles as `LAUNCHED` with
outcome `UNVERIFIABLE`, and the user-facing sentence says the action was opened and that the
assistant cannot tell what happened next.** It never upgrades to `COMPLETED`, and the word "sent"
never appears for such a tool.

| Tool | Side effect | Can it be verified? | Settled outcome | Notes |
|---|---|---|---|---|
| `contacts.lookup` | none | n/a (the read is its own evidence) | `COMPLETED` | Exempt from receipts and grants. |
| `calendar.list` | none | n/a | `COMPLETED` | Exempt from receipts and grants. Available on both platforms: `READ_CALENDAR` on Android, **full EventKit access on iOS** — the write-only EventKit level is never requested, because a write-only grant cannot answer "what's on my calendar tomorrow". |
| `calendar.create` | external | **Yes** — re-query by the returned event reference and compare title, start and end | `VERIFIED` on match, `COMPLETED` if the reference is returned but the read-back fails, `FAILED` on mismatch | The only externally visible write that reaches `VERIFIED`. The read-back itself needs read access, so iOS asks for full EventKit access here too. |
| `calendar.update`, `calendar.delete` | external | **Yes** — re-query and compare, or confirm absence | `VERIFIED` | Same mechanism as create. |
| `phone.dial` | external | **No** — no call-state read-back is attempted | `LAUNCHED` + `UNVERIFIABLE` | Default opens the dialler with the number filled in. Direct placement requires a standing grant. |
| `whatsapp.open_chat` | external | **No** — opening a chat says nothing about sending | `LAUNCHED` + `UNVERIFIABLE` | Prepare and hand off only. Attachments and voice messages are rejected with `UNSUPPORTED_CAPABILITY`. |
| `maps.search` | external | **No** | `LAUNCHED` + `UNVERIFIABLE` | Read-only in effect: no confirmation required. |
| `maps.navigate` | external | **No** | `LAUNCHED` + `UNVERIFIABLE` | Confirmation required unless granted. |
| `schedule.create`, `schedule.cancel` | internal | **Yes** — re-read this app's own schedule store | `VERIFIED` | Internal writes are atomic, so they are also retry-safe. |
| `notify.post` | external | **No** — the notification shade offers no read-back | `LAUNCHED` + `UNVERIFIABLE` | Reported as "a notification was requested". |

### Honest reporting

The user-facing sentence for each step is produced by a pure function from `(toolName, outcome,
failureKind)` to text. The model never writes it, and no final summarising Agent Turn exists — the
completion report is assembled from receipts, which saves an inference permit and removes the
hallucination surface entirely.

The function is constrained by construction and asserted by test: for every tool with
`sideEffect = EXTERNAL` and `verifiability = false`, no output string may contain "sent",
"delivered", "placed the call", "started navigation" in the past tense, or any other claim of
completed effect. The canonical phrasings are:

- `VERIFIED` — "Added it to your calendar and confirmed it's there."
- `COMPLETED` — "The calendar reported the event was created; I couldn't re-read it to confirm."
- `LAUNCHED` + `UNVERIFIABLE` — "I opened WhatsApp with your message ready to send. I can't tell
  whether it was sent — please check the chat."
- `UNKNOWN` — "The app was interrupted while that was happening, so I don't know whether it took
  effect. Tell me whether to treat it as done, run it again, or drop it."
- `FAILED` — one sentence per `FailureKind`, written for the user, never an exception string.

The plan report is a list of these sentences, one per step, preceded by a count line ("3 steps:
1 confirmed, 1 opened but unverifiable, 1 not attempted").

### Idempotency, write-ahead receipts and the crash window

A step's **idempotency key** is a SHA-256 over the canonical string
`planId|stepId|toolName|canonicalArgsJson`, where canonical JSON has object keys sorted, no
whitespace, and every string value normalised to Unicode NFC. The key is stable across retries of
the same step: a retry reuses it, so a retry cannot become a second action. A deliberate "run it
again" creates a *new* step with a new step id and therefore a new key — the user is asking for a
second action, not a retry.

The **Action Receipt** is the write-ahead record. Before any `EXTERNAL` or `INTERNAL` tool is
invoked, the orchestrator writes a receipt with phase `DISPATCHED`, the key, the tool name, the
canonical arguments, the plan and step identifiers and the dispatch timestamp, using the atomic
write path. Only after that write succeeds is the tool called. When the tool returns, a second
atomic write replaces the receipt with phase `SETTLED`, the outcome, the result payload and the
settle timestamp. Read-only tools write no receipt.

Deduplication, checked immediately before dispatch:

- A `SETTLED` receipt for this key exists → the step settles immediately with the **recorded**
  outcome and is flagged as replayed. The tool is not called. This is what makes "do not execute
  duplicate actions after a crash or retry" true rather than aspirational.
- A `DISPATCHED` receipt with no settle record exists → the dangerous window. The step settles with
  outcome `UNKNOWN`, the plan moves to `WAITING_FOR_USER` with reason `AWAITING_UNKNOWN_DECISION`,
  and the user chooses: treat as done (record `LAUNCHED` + `UNVERIFIABLE`), run again (new step,
  new key), or drop it (abandon the step).
- No receipt exists → dispatch normally.

**Retry safety is a declared property, not a guess.** A tool with `retrySafety = IDEMPOTENT` may be
retried automatically: up to two attempts, with a fixed 500 ms then 2 s backoff, and only for
failures where the effect certainly did not land (`PLATFORM_ERROR` before the hand-off,
`PERMISSION_DENIED` on a re-check). A tool with `retrySafety = NOT_IDEMPOTENT` is never retried
automatically; a timeout on such a tool settles as `UNKNOWN`, not `FAILED`, because the effect may
well have landed. `calendar.create`, `phone.dial`, `whatsapp.open_chat`, `maps.navigate` and
`notify.post` are all `NOT_IDEMPOTENT`; `schedule.create`, `schedule.cancel` and every internal
store write are `IDEMPOTENT` because they upsert by key.

The window cannot be closed, only handled honestly: a process can die between the platform call and
the settle write, and no amount of ordering removes that. The design's answer is that the ambiguous
case is surfaced to the user as `UNKNOWN` and never silently resolved in either direction.

### Authorization and grants

A **Grant** is a record: identifier, tool name, an optional scope (a contact identifier, a calendar
identifier, a destination string, or null for "any argument"), a mode, the creation time, an expiry
time, a revocation time, and the source (`USER_TURN`, `USER_SETTINGS`, `NOTIFICATION_ACTION`).

Confirmation policy per tool:

| Policy | Tools | Behaviour |
|---|---|---|
| `NEVER` | `contacts.lookup`, `calendar.list`, `maps.search`, `schedule.create`, `schedule.cancel` | Runs without asking. Nothing externally visible is changed, or the change is to this app's own store. |
| `ALWAYS` | `calendar.create`, `calendar.update`, `calendar.delete` | Asks on every invocation unless a matching standing grant exists. |
| `GRANTABLE` | `phone.dial`, `whatsapp.open_chat`, `maps.navigate` | Asks once; the user may approve once or approve standing. |

Two separate things are called permission here and must not be confused. A **Grant** is this app's
own, per-tool, time-bounded authorisation to perform a tool call. An **OS permission** is the
platform's consent to touch a system store. Both are required for a tool that needs them, and
neither substitutes for the other: a standing grant does not create a calendar permission, and a
granted calendar permission does not waive a confirmation.

For calendar work the OS permission is read-and-write on both platforms — `READ_CALENDAR` plus
`WRITE_CALENDAR` on Android, and **full EventKit access** on iOS, requested once when the first
calendar tool runs. The write-only EventKit level is never requested and never used as a fallback,
because `calendar.list` must answer date-range questions on both platforms and because the
read-back that produces `VERIFIED` needs read access. The permissions screen lists calendar access
as a single revocable entry per platform, alongside the grants.

A grant is **per-action or standing**, never implicit:

- *Once* — covers exactly this step of this plan, and is consumed when the step settles.
- *Standing* — covers the tool (optionally scoped) until it expires or is revoked. Default expiry is
  30 days from creation; the hard maximum is 90 days; expiry is never extended silently, and
  renewing is an explicit user action.

Grants are revocable at any time from a permissions screen that lists every grant with its tool,
scope, mode, creation and expiry, and a Revoke action. Revocation takes effect immediately: a plan
step that has not yet been dispatched re-checks its grant and returns to `AWAITING_GRANT`, and every
schedule that depended on the revoked grant is downgraded to `REMINDER` mode on its next fire.

A scheduled automation stores the identifier of the grant it was created under. At fire time the
scheduler re-validates: the grant exists, is not revoked, has not expired, and still covers the tool
and scope of each step. If any check fails, the schedule degrades to `REMINDER` mode for that
occurrence — a notification with "Run now" and "Dismiss" — and the downgrade is reported to the user.
Automation is never a way to spend an authorisation the user no longer holds.

The confirmation card shows the **resolved** arguments, not the model's request: the contact's
display name and number, the message text verbatim, the destination, the event title and start. It
offers Approve once, Approve always for this tool, and Deny. Deny abandons the step with outcome
`SKIPPED` and reason `USER_DENIED`; the plan continues only if the step was marked optional.

A grant is never created by the model, by a plan, or by a schedule. It is created only by an
explicit user action in the UI or on a notification action, and its source is recorded.

### Persistence layout, atomic writes and the in-memory index

Everything lives under the same root the existing stores use, in a new `agent` directory:

```
agent/plans/<planId>.json          one plan, rewritten atomically on every transition
agent/receipts/<idempotencyKey>.json   one receipt per step attempt, keyed by filename
agent/memory/<memoryId>.json       one memory item
agent/schedules/<scheduleId>.json  one schedule
agent/grants.json                  the grant list (small, user-inspectable, pretty-printed)
agent/action-log/<yyyyMMdd>.jsonl  append-only action history, one line per attempt
```

Every store takes `(fs: FileSystem, rootDir: String)` by constructor injection, uses
`kotlinx.serialization` with `ignoreUnknownKeys = true`, and degrades to an empty result rather
than throwing — the same contract the existing stores honour.

**Atomic writes.** Every write goes to `<name>.tmp` in the same directory, is flushed, and is then
promoted with the repository's existing okio atomic-rename compatibility helper (delete-then-move
with a copy fallback), which the Model Downloader already relies on. A torn write therefore leaves
either the previous file or the new one, never a half-written plan.

**In-memory index.** Each store builds its index once at construction by listing its directory and
parsing each file, then serves every read from memory and updates memory on every write. No
operation re-reads the directory or re-parses unrelated files. The conversation store's
rewrite-everything-and-re-read-everything behaviour is explicitly **not** copied. There are no
separate on-disk index files: an index that can desync from its items is a second source of truth,
and the item files are the truth.

A file that fails to parse is **quarantined**, not deleted: it is renamed to `<name>.corrupt`, the
index records the quarantine, and the permissions screen shows a "needs attention" row. A corrupt
plan never crashes a screen and never silently disappears.

Receipts are pruned on a schedule: receipts older than 90 days and belonging to settled plans are
deleted at startup, which bounds the directory without ever removing a receipt for an unsettled step.

### Memory: deterministic commands, store and retrieval

Memory is written only by an explicit instruction, parsed deterministically. There is no
model-driven extraction, and the assistant never decides on its own that something is worth
remembering.

**The Memory Command parser** runs before any inference, on every user turn — and only when the
opt-in gate is on; with the gate off the parser is not invoked at all and the turn goes straight to
the model. It is a set of anchored, case-insensitive patterns over the trimmed message, after an
optional politeness prefix, in **English and Arabic at full parity**: the two pattern sets are the
same intents with the same anchors, the same capture groups, the same precedence and the same
refusal behaviour, and the parser is built as one intent table with a pattern list per language
rather than as an English matcher with an Arabic patch.

Politeness prefixes stripped before matching: English "please", "can you", "could you", "hey";
Arabic "من فضلك", "لو سمحت", "ممكن", "يا".

- *Save* — English `remember (that)? X`, `save (this|that) (address|number|note|task|place)? X`,
  `don't forget (that)? X`, `note that X`, `keep in mind (that)? X`; Arabic `تذكّر (أنّ)? X`,
  `تذكر (أن)? X`, `احفظ (لي )?(هذا|هذه)? (العنوان|الرقم|الملاحظة|المهمة|المكان)? X`,
  `لا تنسَ (أنّ)? X`, `لا تنسى (أن)? X`, `سجّل (أنّ)? X`, `ضع في اعتبارك (أنّ)? X`.
- *Forget* — English `forget (what I told you )?(about )?X`, `delete (the )?memory (about )?X`,
  `stop remembering X`; Arabic `انسَ (ما أخبرتك )?(عن )?X`, `انسى (ما قلت لك )?(عن )?X`,
  `احذف (الذاكرة )?(عن )?X`, `توقف عن تذكّر X`.
- *Inspect* — English `what do you (remember|know) about X`, `show (me )?(my )?memories`,
  `list (my )?memories`, `what did I ask you to remember`; Arabic `ماذا (تتذكر|تعرف) عن X`,
  `اعرض (لي )?(ذكرياتي|ما تتذكره)`, `ما الذي طلبت منك تذكّره`.

A message matching no pattern in either language is not a memory command and goes to the model
unchanged. A message that looks like a memory instruction but cannot be resolved — in either
language — is refused with an explicit sentence in the language the user wrote in, and nothing is
written: a silent miss is better than a wrong write, and the refusal is never language-specific.
Arabic input is normalised before matching — Arabic-Indic digits folded to ASCII, alef variants
(`أ`, `إ`, `آ`) folded to `ا`, teh marbuta and alef maqsura folded, and tatweel and diacritics
stripped — so a spelling variant never changes the parse.

**Category** is inferred from keywords, never from the model, and the keyword tables carry an
English and an Arabic entry set of equal coverage: address/street/place/home/work and
عنوان/شارع/مكان/بيت/منزل/عمل → `LOCATIONS`; a person word (manager, colleague, wife, brother,
doctor / مدير، زميل، زوجة، أخ، طبيب) plus a name → `CONTACTS`; prefer/favourite/usually/always and
أفضّل/مفضل/عادةً/دائماً → `USER_PROFILE`; need to/must/by *date* and أحتاج/يجب/قبل *تاريخ* → `TASKS`;
otherwise `CONTEXT`. The category is stored and editable in the inspector.

**Provenance and importance.** Because the only writer is an explicit user instruction, every item
records `provenance = USER_EXPLICIT` or `USER_CORRECTION`. There is no model-assigned confidence,
and the inspector shows provenance instead of a made-up number. Importance is 1–5, defaulting to 3
and raised to 5 when the text contains an absoluteness marker — "always", "never", "important", or
the Arabic "دائماً", "أبداً", "مهم" — and it is user-editable.

**Duplicate and correction handling.** Before a save, the text is normalised (lowercased, punctuation
stripped, whitespace collapsed, Arabic folded by the same rules the parser applies) and compared
with existing items. An exact normalised match updates `lastConfirmedAtMs` and merges categories
instead of adding a second item. If the *subject* — the text before the first copula (`is`, `are`,
`was`, `were`, `that`, `to`, or the Arabic `هو`, `هي`, `أنّ`, `أن`, `إلى`) — matches an existing
item and the rest differs, the new item **supersedes** the old: the old item records `supersededById`
and is excluded from retrieval, and the new item records `supersedesId`. Anything looser than that is
left to the user in the inspector, because fuzzy merging deletes facts the user wanted.

**Forget** tombstones rather than erases: the item records `deletedAtMs` and is excluded from
retrieval, remaining recoverable in the inspector for 30 days before being purged. A forget command
matching several items parks the turn with a numbered list and the user picks; matching none
produces the equivalent of "I have nothing saved about X" in the language the user wrote in. The
numbered list and the pick are language-neutral records, so a disambiguation started in one language
can be answered in the other.

**Retrieval** is deterministic and reuses the existing BM25 ranker over `(title = category, snippet =
text)` pairs, with a recency tiebreak and an importance weight. The always-included set is at most
eight `USER_PROFILE` items with the highest importance. The result is capped by the memory block's
share of the Context Budget.

**Inspection** is a screen listing items grouped by category, each showing text, category,
provenance, importance and dates, with edit and delete. **Export** writes a single JSON file of all
non-tombstoned items under the app root and reports the path; import is out of scope.

Secrets are never stored: any save whose text contains a token-shaped run (a long alphanumeric string,
an `sk-`/`hf_` prefix, or a `Bearer` header) is refused with an explanation, because a pasted
credential must not become a durable fact about the user.

### Plan commands

The **Plan Command parser** also runs before inference — and only when the opt-in gate is on — so
questions about what happened are answered from records and never from chat history. Like the
Memory Command parser it covers English and Arabic at full parity, over the same Arabic
normalisation, with one intent table and a pattern list per language.

- *Continue* — English "continue", "carry on", "resume", "keep going"; Arabic "تابع", "أكمل",
  "كمّل", "واصل" → resumes the most recent unfinished plan from its first unsettled step.
- *Status* — English "what's left", "what steps are left", "what are you doing", "status"; Arabic
  "ما المتبقي", "ما الخطوات المتبقية", "ماذا تفعل", "الحالة" → renders the plan state block as a
  user-facing list with each step's outcome phrase.
- *Outcome query* — English "did you send the message", "did it work", "what happened"; Arabic
  "هل أرسلت الرسالة", "هل نجحت", "ماذا حدث" → answers from the receipt for the named step, or for
  every settled step when no step is named.
- *Cancel* — English "cancel", "stop the rest", "cancel the remaining steps"; Arabic "ألغِ",
  "أوقف الباقي", "ألغِ الخطوات المتبقية" → sets the cancel flag.
- *Skip* — English "skip step 2", "skip the maps one"; Arabic "تخطَّ الخطوة 2", "تخطَّ خطوة الخرائط"
  → abandons that step with outcome `SKIPPED`.
- *Disambiguate* — English "the second one", "2", "Ahmed Mansour"; Arabic "الثاني", "2",
  "أحمد منصور" → resolves a pending clarification by ordinal or by exact name substring. Ordinals
  are matched in both forms: "first/second/third…" and "الأول/الثاني/الثالث…", with Arabic-Indic
  digits folded to ASCII before matching.

A plan command that cannot be resolved in either language is answered as an ordinary turn rather
than guessed at, and the answer is rendered in the language the user wrote in.

Plan commands are answered from the store even while a plan is `RUNNING`: they never wait for
the inference permit, because asking what is happening must not be blocked by the thing that
is happening.

When a plan command and a memory command both match, the memory command wins, because an explicit
instruction about the user's data outranks a question about work in progress. When neither matches,
the turn goes to the model.

### The orchestrator

Plan-then-execute, with bounded re-planning:

0. **Gate check.** The orchestrator is entered only when `agentEnabled` is true. With the gate off,
   `create`, `resume`, `dispatch` and `report` all return without touching a store, no planning Agent
   Turn is made, no receipt is written and no platform integration is called. A persisted plan is
   read-only while the gate is off: it is neither resumed, nor dispatched, nor cancelled, nor
   modified. A schedule's fire path degrades to a plain notification with no agent action attached,
   and the notification says the assistant is off.
1. The user's objective is stored verbatim (capped at 2000 characters) as the plan's objective.
2. One planning Agent Turn produces the whole ordered step list. Every tool name and argument shape
   is validated **before** the plan is persisted, so a plan that reaches disk is executable.
3. Steps execute in order, each dispatching through the receipt protocol. No further inference is
   needed for a plan that succeeds.
4. A re-plan Agent Turn is allowed only when a step fails, when a dependency cannot be resolved, or
   when the user asks for a change; at most two re-plans per plan. Settled steps are preserved; only
   steps from the first unsettled index onward are replaced.

Steps may reference an earlier step's result with the placeholder `{{step:<index>.<jsonPointer>}}`,
resolved at dispatch time from that step's settled payload. A step containing a placeholder
automatically depends on the referenced step and is not dispatched until it settles. An unresolved
placeholder fails the step with `MISSING_DEPENDENCY` and triggers one re-plan turn.

Hard caps: at most 12 steps per plan, at most 6 Agent Turns per plan, at most 2 re-plans, at most 1
repair turn per Agent Turn. Exceeding any cap fails the plan with a plain explanation. Steps run
strictly sequentially — the engine has one permit, so parallelism would buy nothing and would make
ordering guarantees impossible.

Cancellation sets a flag. A step already `DISPATCHED` is allowed to settle and is never abandoned
mid-flight; every `PENDING` and `AWAITING_GRANT` step becomes `ABANDONED` with outcome `SKIPPED`; the
plan becomes `CANCELLED`. Settled work is never undone.

The orchestrator exposes `StateFlow<Plan?>` for the active plan, `StateFlow<List<PlanSummary>>` for
the index, and `StateFlow<PendingDecision?>` for whatever the user is being asked. All three are
collected in Compose with `collectAsState()`, like every other state in the app.

### Step result placeholders and the plan state block

The plan state block is the assistant's only memory of a running plan inside a prompt, and it is
rendered from the persisted plan, not from chat. It contains: the objective (truncated to 200
characters), one line per step in the form `index. toolName — phase/outcome — summary` (at most 12
lines, with a "N earlier steps settled" prefix when the plan is longer), the pending user decision
if any, and the last tool result summary (truncated to 300 characters). It is rebuilt on every Agent
Turn and is the reason a re-plan can reason about what already happened.

### The context budget

The engine fails hard when the tokenised prompt reaches the context window, so the assembler must
never produce a prompt at the ceiling. The window in use is the one `AppGraph` asked for when it
loaded the model — 8192 tokens at 8 GB of RAM or more, otherwise 4096.

**The budget below is the agent budget.** With the opt-in gate off, the assembler builds only the
ordinary chat prompt: no tool catalogue block, no memory block and no plan state block are
allocated, rendered or accounted for, and the whole remainder belongs to conversation history. The
catalogue-truncation, memory-shrink and plan-shrink rules have nothing to shrink in that state.

**Token estimation.** The bridge exposes no tokenizer, so the assembler estimates conservatively as
`ceil(utf8ByteLength / 2)`. That overestimates English by roughly a factor of two and underestimates
nothing that matters: it is safe for Latin, Arabic and CJK alike, where a per-character estimate
would be badly optimistic for the latter two.

**The ladder we cannot see.** The bridge walks `n_ctx → n_ctx/2 → n_ctx/4` on allocation failure and
does not report which rung it landed on. Rather than change the bridge, the assembler treats the
requested size as the ceiling, reserves a safety margin, and adapts: if a generation returns the
"prompt longer than context window" error, the assembler halves the budget and retries the same
Agent Turn once. If the halved attempt also fails, the turn fails with `CONTEXT_TOO_SMALL` and a
plain message — never a hard engine failure surfaced to the user.

**Allocation**, in absolute tokens, measured against the window `W` with 64 tokens held back as a
safety margin:

| Block | Cap | Evictable? |
|---|---|---|
| Generation reserve | `min(level budget, W / 2)` — 448 tokens for an Agent Turn | never |
| System prompt and protocol header | 600 tokens | never |
| Tool catalogue | 900 tokens | truncated by relevance, never dropped below 500 |
| Memory block | 700 tokens | shrinks to 300 before history is touched |
| Plan state block | 500 tokens | shrinks to 250 before history is touched |
| Conversation history | the remainder, at least 400 tokens | yes |

Priority order when the total exceeds the budget: the generation reserve and the system header are
untouchable; then the tool catalogue is truncated by relevance; then memory shrinks; then plan state
shrinks; then history is evicted. If the fixed blocks alone still exceed the budget, history is
dropped entirely and the turn fails with `CONTEXT_TOO_SMALL` rather than sending an oversized prompt
to the engine.

**Catalogue truncation by relevance.** When the catalogue exceeds its cap, tools are ranked against
the user's text with the existing BM25 ranker over synthetic entries (`title = tool name`, `snippet =
description`) and the top-ranked tools are kept, with read-only tools and tools holding a standing
grant ranked first. Tools are never hidden because they need confirmation — the model must be able
to ask for something the user can then approve.

**History eviction.** Keep the first user message (the original objective) and the most recent
messages; drop whole messages from the middle, oldest first, never splitting a message; replace the
dropped span with one synthetic line, "… N earlier messages omitted …". Dropping a turn drops its
ToolStep rows with it.

**No model-based summarisation.** Summarising evicted history with the model is rejected: it costs
an inference permit, it can invent history, and it duplicates work the plan state block already
does. The plan state block — objective, per-step outcomes, last result — *is* the summary, and it is
built deterministically from persisted records.

### Concurrency policy and the Inference Arbiter

The engine decodes on a single-permit dispatcher and `cancel()` acts on one shared native handle, so
the arbiter owns both and every caller goes through it.

- **The foreground wins.** A background Agent Turn never starts while a foreground turn is active or
  queued. Foreground means a chat turn, a voice turn, or a user-initiated plan step.
- **A running background inference may be cancelled to make room**, but only while it is still
  *inferring* — that is, before a tool call has been parsed and before any receipt has been written.
  Cancelling at that point has no side effect to lose. Once a tool is dispatched, the background turn
  is never cancelled; the foreground turn waits for it, showing "waiting for a background step"
  with the remaining wall-clock cap.
- **`cancel()` is routed, not global.** `ChatViewModel.stopGeneration()` asks the arbiter to cancel
  the foreground turn only. The arbiter calls the engine's `cancel()` only when it holds the permit
  and no other lane owns it. A background lane has its own cancellation flag, so pressing Stop can
  never abort a step that is mid-side-effect.
- **One plan at a time.** At most one plan is `RUNNING` at any moment; a second plan requested while
  one is running is queued and shown as queued. Two concurrent plans would contend for the permit and
  for the user's attention, and ordering between them would be undefined.
- **No background model load.** A background trigger never calls the model-loading path. If a
  scheduled automation needs reasoning and the model is not warm, the trigger degrades to
  `REMINDER` mode. Cold-loading multi-gigabyte weights inside a background worker is a kill risk and
  a battery cost that a notification does not justify.
- **Memory pressure keeps its existing priority.** A memory warning evicts a warm model as it does
  today, and a background plan step never triggers or blocks an eviction.

### Scheduling and background execution

A **Schedule** is persisted with: identifier, title, mode (`REMINDER` or `AUTOMATION`), a trigger
(one-shot at an instant, or recurring with frequency, weekdays, hour and minute), the wall-clock
local time and the IANA zone captured at creation, a plan template for automation, the grant
identifier it depends on, the next fire time, the last fire time, the timing mode it was last armed
with (inexact by default), and a state (`ACTIVE`, `SNOOZED`, `COMPLETED`, `CANCELLED`, `MISSED`).

No schedule is created, armed or fired while the opt-in gate is off. A trigger that arrives while
the gate is off delivers the plain reminder notification and takes no agent action, and says that
the assistant is off; an existing schedule is left in its persisted state, never advanced and never
deleted, and becomes active again when the gate is turned back on.

**Reminder mode** notifies and waits. **Automation mode** executes a plan at the fire time, subject
to three gates, all of which must pass or the occurrence degrades to reminder mode:

1. every step's tool is `backgroundCapable`;
2. the grant is still valid for every externally visible step;
3. the model is already warm, or no step needs inference at all (a plan whose steps are fully
   resolved needs none).

Gate 1 is where platform reality bites. On both Android and iOS an app in the background may not
start another app: Android restricts background activity launches and iOS forbids them outright.
Therefore every tool that opens an application is `backgroundCapable = false`, and any automation
containing one degrades to a reminder with a "Run now" action that opens this app and continues the
plan in the foreground. The assistant says so; it does not pretend to have acted.

**Missed occurrences.** On app start, after boot, and after a long idle period, any `ACTIVE` schedule
whose next fire time is more than 60 seconds past — plus the platform's disclosed inexact tolerance,
so that an alarm which is merely late within its normal window is not misreported as missed — is
marked `MISSED` and surfaced exactly once with "Run now" and "Dismiss". A recurring schedule
immediately computes its next occurrence and re-arms. An automation that missed its window by more
than 15 minutes is never fired late — acting on stale timing is worse than asking, and inexact
delivery must not become a licence to act after the moment has passed.

**Time zones.** Schedules store a wall-clock time plus the zone captured at creation. A zone change
recomputes the next fire time; a one-shot that would move into the past is surfaced as `MISSED`
rather than fired.

**Snooze** is offered for 10 minutes and 1 hour, capped at three snoozes per occurrence.

**Android mechanics.** Time triggers are armed with `AlarmManager` using an **inexact
allow-while-idle alarm by default**. The app does not request `SCHEDULE_EXACT_ALARM`: reminders are
created, armed and delivered without it, and the app never prompts for it and never treats its
absence as a degraded or failed state. `setExactAndAllowWhileIdle` is used only when the platform
reports that the exact-alarm permission is already held, which happens only if the user granted it
themselves in system settings — an explicit user opt-in, never an app-initiated request.

The tolerance is disclosed rather than hidden. Because an inexact alarm is batched by the system,
a reminder can arrive up to about fifteen minutes after its nominal time, and longer while the
device is in Doze. The UI says so in three places: on the confirmation card when a schedule is
created, on the schedule's row in the schedules screen, and in the sentence the assistant produces
when it reports that a reminder was set. Nothing in the app claims minute-exact firing unless the
exact-alarm permission is actually held, and in that case the sentence says exact timing is in
effect. A boot receiver re-arms every active schedule after `BOOT_COMPLETED` and after a package
replace, and app start re-arms as well, because alarms do not survive a reboot. Delivery runs in a
broadcast receiver using a bounded coroutine; no foreground service is used. WorkManager is
deliberately not adopted: its periodic floor and constraint model buy nothing for a single time
trigger, and adding an Android-only dependency to a shared module for that is a poor trade.

**iOS mechanics.** Reminder mode is a `UNCalendarNotificationTrigger` (repeating for a recurring
schedule) registered with `UNUserNotificationCenter`; snooze is a `UNTimeIntervalNotificationTrigger`.
Local notifications survive a reboot, so the boot-recovery requirement is satisfied by the system
rather than by code. iOS delivers no callback for a notification that was missed while the device
was off, so the app reconciles on next foreground exactly as it does on Android. Background task
scheduling is not used: it is throttled, it cannot open another app, and it must not load a model.

### Notifications

Two categories on both platforms: reminders and agent decisions. Actions are identical in kind:
**Run now**, **Snooze 10 min**, **Snooze 1 hour**, **Dismiss**, and for an unknown-outcome step
**Mark as done**, **Run again**, **Cancel plan**.

Tapping a notification or an action opens the app and delivers the plan or schedule identifier to the
shared layer through a single entry point on each platform — an intent extra read in the Android
activity, and a delegate callback forwarded through the existing Swift-visible bridge object on iOS,
in the same shape as the existing memory-warning and background hooks. The shared layer resolves the
identifier, resumes the plan and posts the result as a notice. With the opt-in gate off, the same
entry point resolves the identifier and resumes nothing: it shows the reminder and says the
assistant is off.

If notification permission is denied, reminders still fire: they surface as an in-app banner and a
row on the briefing screen, and the app says plainly that notifications are off.

### Voice interaction

The agent layer reuses the existing speech controller rather than adding a second audio path. Three
rules:

- A plan report, a confirmation prompt and a pending-decision question are spoken through the
  existing controller when the voice session is open, and shown as cards when it is not.
- Spoken approval is resolved deterministically in English and Arabic at parity: "yes", "approve",
  "go ahead", "do it" and "نعم", "موافق", "تفضل", "افعل" approve once; "always" and "دائماً" approve
  standing; "no", "cancel", "don't" and "لا", "ألغِ", "لا تفعل" deny. The model is never asked to
  interpret an approval, because a misheard "no" must not become a yes.
- No tool that opens another application is dispatched while the microphone is open. The step waits,
  the plan reports `AWAITING_FOREGROUND`, and the session is told it is waiting rather than having
  the app switch out from under a dictation.

### Android and iOS parity

Every capability exists on both platforms behind a common interface. Where the platforms genuinely
differ, the difference is a **declared property of the tool** (`backgroundCapable`), not a fork in
the orchestrator, and the user is told what happened.

| Capability | Android | iOS |
|---|---|---|
| Contact lookup | Contacts provider, `READ_CONTACTS` | Contacts framework, `NSContactsUsageDescription` |
| Dialler | `ACTION_DIAL`, or `ACTION_CALL` under a standing grant | `tel:` URL opened through the system |
| WhatsApp hand-off | `https://wa.me/<e164>?text=…` via an intent, with a package-visibility query | Same URL through the system open-URL path |
| Maps search and navigation | `geo:` query intent, navigation intent | Maps URL scheme |
| Calendar read and write | Calendar provider, `READ_CALENDAR` / `WRITE_CALENDAR` | EventKit with **full access** requested (`NSCalendarsFullAccessUsageDescription`); the write-only level is never requested |
| Calendar read by date range ("what's on my calendar tomorrow") | `READ_CALENDAR` query over the provider | EventKit full-access query over the same date range; identical results shape |
| Verification of a calendar write | Re-query by event reference | Re-fetch by event identifier |
| Reminder delivery | `AlarmManager` plus a boot receiver | Local notification trigger |
| Notification actions | Notification actions with a pending intent | Notification actions with a delegate callback |
| Exact timing | **Inexact by default**, with a disclosed tolerance; exact only when the user has granted the exact-alarm permission themselves | Exact by system design |
| Opening another app from the background | Not permitted | Not permitted |

Both platforms therefore agree on the two rules that matter: intent tools are foreground-only, and
an automation that cannot honour its gates degrades to a reminder. The plan engine, the stores, the
protocol, the parsers, the grants and the reporting are entirely shared code with no platform
branches.

**Manifest and property-list additions.** Android: `READ_CONTACTS`, `CALL_PHONE` (used only under a
standing grant), `READ_CALENDAR`, `WRITE_CALENDAR`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`,
`VIBRATE`; a boot receiver; and `<queries>` entries for the `tel`, `geo` and `wa.me` schemes and the
Maps package, because Android 11+ package visibility would otherwise make the intents resolve to
nothing — the same trap the existing speech queries already document. `SCHEDULE_EXACT_ALARM` is
**not** a permission the app requests: reminders are armed inexactly by default. The declaration is
present only so that a user who chooses to grant exact alarms in system settings is honoured, and
the app never prompts for it, never links to it as a prerequisite and never treats its absence as an
error. iOS: contacts, calendars and notification usage descriptions, with the calendar entry being
the **full-access** key `NSCalendarsFullAccessUsageDescription`; the write-only calendar key is not
declared and the write-only access level is never requested, so a read tool and a write tool ask for
the same single full-access grant.

**Calendar access is read-and-write on both platforms.** iOS asks for full EventKit access, not
write-only, so `calendar.list` answers date-range questions on iPhone exactly as `READ_CALENDAR`
does on Android, and so the read-back that turns a calendar write into `VERIFIED` is possible on
both. The prompt copy says what full access means in plain words — the assistant can read the
events on the device calendar and add, change or remove events it created — and the permissions
screen shows calendar access as one revocable entry on each platform. A denied or restricted grant
becomes `PERMISSION_DENIED` with a shortcut to system settings; there is no silent downgrade to a
write-only level, because a level that cannot read cannot verify.

Runtime permissions are requested at the moment a tool first needs them, never at startup and never
as a side effect of enabling the assistant, and a denial becomes a `PERMISSION_DENIED` failure with a
sentence that names the permission and offers a shortcut to the app's settings page.

### User interface surfaces

The existing design system is reused unchanged: tokens from the theme, `Tag`, `StatusPill`,
`SectionCard` and the ToolStep chip language. No new visual vocabulary is introduced.

- **Assistant switch** under Settings, off by default: one control, with copy naming what turning it
  on adds — tools that can open other apps, memory that persists facts, plans that survive
  interruption, and reminders. With it off, no plan card, confirmation card or briefing row is
  rendered, and the memory inspector, schedules, permissions and action-log screens are not
  reachable; the data they would show stays untouched on disk and returns when the switch is turned
  back on. Turning the switch on requests no permission.
- **Plan card** in the chat turn: one row per step with a status pill derived from phase and outcome,
  the tool's plain-language title, and the outcome sentence. It reuses the ToolStep chip idiom — a
  collapsed summary that expands to per-step detail — so an agent plan reads like the work chips the
  app already shows. A running step keeps the live waveform; an unverifiable one uses the warning
  tokens; a verified one uses the success tokens.
- **Confirmation card**: the resolved arguments in mono type, with Approve once, Approve always and
  Deny. It is also readable aloud and answerable by voice.
- **Briefing rows**: `buildBriefing` gains plan, schedule and memory inputs; a stored `TASKS`
  memory item with a due date appears under "Coming up". A plan waiting on the user
  appears under "Needs you" with a Resolve action; a running plan appears under "Working on"; the
  next schedule appears under "Coming up". `BriefingAction` gains `OPEN_PLAN`, `RESUME_PLAN` and
  `RESOLVE_DECISION`. Because `buildBriefing` is already a pure function over a `BriefingInput`, this
  extension is unit-testable without Compose. None of these rows is produced while the opt-in gate
  is off.
- **Permissions screen** under Settings: every grant with tool, scope, mode, creation, expiry and
  Revoke; plus quarantined files and any downgrade notices.
- **Memory inspector** under Settings: grouped list, edit, delete, export, and a tombstone view with
  restore.
- **Schedules screen** under Settings: every schedule with its mode, next fire time and state, plus
  cancel and mode display.
- **Action log** under Settings: the append-only history, grouped by day, each line an outcome
  phrase.

The routing shell is unchanged: no navigation library is added, and the plan card lives inside the
chat tab rather than becoming a fourth tab. Cross-tab state stays hoisted in the app composable so
that glancing at the briefing does not discard a half-typed message.

### Failure handling

Every failure is a `FailureKind` with a user-facing sentence; no exception message ever reaches the
UI.

| Situation | Behaviour |
|---|---|
| Assistant turned off | The turn is answered as ordinary chat by the plain path; no plan, receipt, memory write or agent trigger is created, and one sentence says the assistant can be enabled in settings. |
| Model not downloaded or not loaded | The turn is refused before any plan is created, with the existing "download a model first" path. |
| Malformed tool call after one repair | Step `FAILED` / `MALFORMED_TOOL_CALL`; nothing is dispatched. |
| Missing or mistyped argument after one repair | Plan `WAITING_FOR_USER` / `AWAITING_CLARIFICATION`; the assistant asks for the value. |
| Ambiguous contact | Plan `WAITING_FOR_USER` with a numbered candidate list; resolution is deterministic. |
| No contact match | Step `FAILED` / `NO_MATCH`; the assistant says it found nobody by that name. |
| Target app not installed | Step `FAILED` / `APP_NOT_INSTALLED`; no fallback to another channel is attempted. |
| Permission denied | Step `FAILED` / `PERMISSION_DENIED`, with a link to the app's settings. |
| iOS calendar access write-only or restricted | Step `FAILED` / `PERMISSION_DENIED` with a link to system settings; the app never falls back to the write-only level, so a read never returns a fabricated empty answer. |
| Exact-alarm permission not held | Not a failure. The trigger is armed inexactly, the armed mode is reported, and the sentence states the tolerance. |
| User denies a confirmation | Step `ABANDONED` / `SKIPPED`; plan continues only if the step was optional. |
| Timeout on a non-idempotent tool | Step `SETTLED` / `UNKNOWN`; the user decides. |
| Timeout on an idempotent tool | `FAILED`, retried up to two attempts with backoff. |
| Process killed between dispatch and settle | On resume: `SETTLED` / `UNKNOWN` and a user decision. |
| Prompt at or over the window | Budget halves and the turn retries once; then `CONTEXT_TOO_SMALL`. |
| Network required but unavailable | Step `FAILED` / `NETWORK_REQUIRED`; the assistant says the action needs a connection. |
| Plan step needs an app switch while backgrounded | Plan `WAITING_FOR_USER` / `AWAITING_FOREGROUND`; a notification offers Run now. |
| Corrupt store file | Quarantined, surfaced in the permissions screen; the app keeps working. |
| Agent turn budget exhausted | Plan `FAILED` with "I couldn't work out how to proceed." |

### Offline behaviour

Everything except the following works with no network, with the assistant enabled: memory save,
forget, inspect and retrieval; plan creation and execution; schedule creation and delivery; contacts,
dialler, calendar and notification tools; and the model itself. With the assistant off, the app is
the plain chat app and needs no network for anything it does. The exceptions are stated, not hidden:
opening a Maps *search* or *navigation* hand-off works offline as an intent, but the target app will
need data to render results, and web search was already optional. When a tool needs connectivity, it
fails with `NETWORK_REQUIRED` rather than pretending.

### Settings additions

`AppSettings` gains, all with defaults so existing files keep parsing: `agentEnabled` (default
**false** — the app ships as a plain chat app and the user opts in from settings; when false, no
tool schema, memory block or plan state block enters a prompt, no plan is created, resumed or
executed, no agent action is scheduled, and no agent surface is shown), `agentConfirmationsEnabled`
(default true; when false, only tools with an existing standing grant may run and every other
externally visible tool is refused rather than silently allowed), and `agentHistoryMessages`
(default 12, the soft cap on how much history the assembler prefers to keep). The JSON store keeps
`ignoreUnknownKeys = true`, so an older build reading a newer file degrades to defaults instead of
failing.

The settings screen states, next to the switch, what turning it on adds — tools that can open other
apps, memory that persists facts, plans that survive interruption, and reminders — and turning it on
requests no permission by itself. The switch is the only way the agent surface is reached; there is
no other path, no first-run prompt and no implicit enablement.

## Testing Decisions

### What makes a good test here

A test asserts **external behaviour**: what is persisted, what the user is told, and whether a tool
was invoked. It does not assert internal fields, private helper calls, or the number of times a
collaborator was touched — except where the call count *is* the behaviour, which is exactly the case
for duplicate suppression.

Three properties make a test worth keeping in this codebase:

- It fails for one reason. A test that asserts a plan's status *and* its rendered sentence fails
  twice for one regression; split them.
- It runs on the JVM in commonTest with no device, no network and no clock dependency. Time is
  injected; the engine is faked.
- It reads as a requirement. `unknownOutcomeNeverRetriesTheTool` is a specification; `testStep3` is
  not.

Specifically for this feature, the invariants that must each have a test:

- An unverifiable external tool's sentence never claims the effect happened.
- A settled receipt is never dispatched twice.
- A dispatched-but-unsettled receipt never becomes an automatic retry.
- A prompt is never assembled at or over the budget.
- A revoked or expired grant stops a scheduled automation and downgrades it to a reminder.
- A foreground turn is never blocked by a background turn that has not yet dispatched anything.
- A forget command with several matches deletes nothing until the user chooses.
- With `agentEnabled` false, a turn produces a prompt containing no tool catalogue, no memory
  block and no plan state block, creates no plan, arms no agent trigger and calls no tool.
- Every memory and plan command intent that parses in English parses in Arabic, and every refusal
  in one language is a refusal in the other.
- A schedule armed without the exact-alarm permission is armed inexactly, and its report sentence
  states the tolerance; no sentence claims minute-exact firing when the permission is not held.

### Modules under test, all in commonTest

| Module | What is asserted |
|---|---|
| Tool-call protocol | Round-trip of a well-formed call; fence stripping; span extraction from surrounding prose; rejection of two top-level objects; each rung of the repair ladder; exactly one repair turn. |
| Argument validation | Missing required key, wrong type, unknown key dropped; the specific error text handed to the repair prompt. |
| Tool registry | Name uniqueness and shape; unknown name is a protocol error, not an exception. |
| Outcome phrases | Every `(tool, outcome, failure)` triple yields a sentence; no unverifiable external tool can produce a completion claim. |
| Plan status derivation | The pure function over steps and flags, including the case where every step launched and none verified. |
| Orchestrator | Plan creation from a planning turn; sequential dispatch; placeholder resolution and dependency ordering; grant gating; cancellation semantics; re-plan cap; agent-turn cap; resume from persisted state. |
| Receipt store and idempotency | Key stability across retries; dedup on a settled receipt; the crash window producing `UNKNOWN`; retry policy differing by declared retry safety; pruning never touching unsettled receipts. |
| Plan store | Round-trip; atomic write leaves no torn file; corrupt file is quarantined, not lost; the in-memory index is not rebuilt from disk on a read. |
| Memory command parser | Each save, forget and inspect pattern in English **and** in Arabic, asserted as one parity matrix — for every English form there is an Arabic form with the same captured intent; politeness prefixes in both languages; Arabic normalisation (alef variants, teh marbuta, alef maqsura, tatweel, diacritics, Arabic-Indic digits); a non-matching sentence in either language is not a command; the refusal is produced in the language the user wrote in; the secret-shape refusal. |
| Memory store | Dedup on normalised text; supersede on a changed predicate; tombstone and restore; purge after 30 days; category inference in both languages. |
| Memory retrieval | BM25 ordering; the always-included profile set; the block cap. |
| Plan command parser | Continue, status, outcome query, cancel, skip and disambiguation forms in English **and** in Arabic at parity, including ordinals in both word forms and both digit sets; precedence against memory commands; an unresolved command in either language falls through to the model. |
| Opt-in gate | With the gate off: the pre-turn hook runs no parser, the assembler renders no agent block, the orchestrator creates and resumes nothing, no schedule is armed, the briefing renders no plan or schedule row, and a notification action resumes nothing. With the gate toggled off and on, stored plans, memories, receipts, grants and schedules survive untouched. |
| Context assembler | Per-block caps; eviction order; the first user message survives; no split messages; the omitted-span line; halving on a window error; `CONTEXT_TOO_SMALL` rather than an oversized prompt; with the gate off, no tool catalogue, memory block or plan state block is rendered at all. |
| Inference arbiter | Foreground priority; no background start while foreground is queued; cancellation permitted only before dispatch; one plan at a time. |
| Grant store and policy | Once versus standing; expiry; revocation; scope matching; re-validation at schedule fire time. |
| Schedule store and trigger maths | Next-occurrence computation for one-shot and recurring; zone change; missed detection including the disclosed inexact tolerance; the 15-minute late-automation rule; snooze cap; downgrade to reminder when a gate fails; arming is inexact by default and the armed mode is reported; nothing is armed while the opt-in gate is off. |
| Briefing | Plan and schedule rows land in the right bucket with the right action; with the gate off, no plan, schedule or memory row is produced. |
| Fakes themselves | The fake engine replays scripted chunk sequences faithfully, including a deliberately malformed tool call and a mid-stream cancellation. |

The **fake engine** is a hand-written `LlmEngine` that replays scripted `GenEvent` sequences per turn
and records the prompts it was given. It is the single most important test double in this feature,
because every orchestrator test depends on being able to say "the model emits exactly this". No
mocking library is introduced; the existing convention of hand-written fakes stands.

The **fake tool** implements `Tool` with a scripted result or throw, a call log, and a flag to
simulate a crash between dispatch and settle. The **fake integrations** implement
`PlatformIntegrations` with scripted contact candidates, calendar references and capability probes.

### Prior art to imitate

- `RagAugmentorTest` — a hand-written `FakeProvider`, cap assertions, and a degradation test that
  asserts a notice rather than an exception. The tool layer's degradation tests follow this shape
  exactly.
- `ChatRepositoryTest` — `FakeFileSystem` round-trip plus a corrupt-file test that asserts the store
  returns empty rather than throwing. Every new store test starts from this.
- `VoiceSessionTest` — scripted platform engines behind interfaces, `runTest` with `runCurrent`, and
  assertions on `StateFlow` values. The orchestrator's state tests follow this.
- `BriefingTest` — a pure function over an input record, asserted bucket by bucket.

### Executable acceptance criteria

The requirements' prose scenarios, restated as pass/fail conditions against the seam above. Each
names the test that fails when the condition is not met. Criteria A to G run with `agentEnabled` set
to true, because that is the state in which the agent surface exists at all; criterion H asserts the
off state.

**A — Memory retrieval.** Scenario A as written relies on automatic extraction, which is out of
scope, so it is split. *A1*: given the turn "Remember that my manager is Ahmed and I prefer
contacting him through WhatsApp", the memory command parser produces two items — one `CONTACTS`, one
`USER_PROFILE` — both with provenance `USER_EXPLICIT`, and both persisted. *A2*: given a later turn
"message my manager" and those two items, the retriever returns both, and the orchestrator resolves
the manager to Ahmed's contact without a contact search by name. Fails if either item is missing,
mis-categorised, or absent from retrieval.

**B — Explicit memory across conversations.** Given "Remember that I need to renew my passport next
month" in one conversation, the item exists in a fresh store instance built over the same
`FakeFileSystem`, and an inspect command in a different conversation returns it. Fails if the item
does not survive a store re-instantiation.

**C — Multi-app workflow.** Given a planning turn that emits three steps (WhatsApp hand-off, Maps
navigation, calendar create) and a granted confirmation for each, the orchestrator dispatches them
in order, writes a receipt per step, records `LAUNCHED`/`UNVERIFIABLE` for the first two and
`VERIFIED` for the third, and produces a report whose sentences match those outcomes. Fails if the
order changes, if a receipt is missing, or if any sentence overclaims.

**D — App closed.** Given a schedule created for a future instant, arming it calls the fake platform
scheduler with that instant, reports the armed timing mode as inexact when the exact-alarm permission
is not held, and the schedule is persisted; a fake "app closed" state in which only the scheduler
fires still delivers a notification with the schedule's actions. Fails if the schedule is only in
memory, if no trigger is armed, if the armed mode is reported as exact without the permission, or if
the report sentence omits the tolerance.

**E — Device restart.** Given a persisted `ACTIVE` schedule and a fresh scheduler with no armed
triggers, the reconciliation path re-arms it; and given a plan with one `DISPATCHED` step and no
settle record, a fresh orchestrator over the same filesystem converts that step to `UNKNOWN` and
parks the plan rather than re-dispatching. Fails if either recovery path is missing.

**F — Interrupted workflow.** Given a plan whose first step settled `LAUNCHED`/`UNVERIFIABLE` and a
process death before the second step dispatched, a fresh orchestrator resumes at step two, calls the
fake tool zero times for step one and once for step two, and the report
still says the WhatsApp step was opened and unverifiable. Fails if step one is dispatched again.

**G — Offline.** Given integrations whose capability probes report no network, memory save, forget,
inspect and retrieval, plan creation and dispatch, schedule creation and delivery, and the contacts,
dialler, calendar and notification tools all succeed; only a tool declaring a network requirement
fails, and it fails with `NETWORK_REQUIRED`. Fails if any of the listed capabilities reports a
network error.

**H — Assistant off by default.** Given a fresh settings file, `agentEnabled` is false. In that
state: a user turn "call Ahmed" is answered by the plain chat path and the recorded prompt contains
no tool catalogue, no memory block and no plan state block; no plan file is created; the memory
command parser is not invoked, so "remember that my manager is Ahmed" stores nothing; creating a
schedule arms no agent trigger and the briefing renders no plan, schedule or memory row. Toggling
the switch on and off again leaves every stored plan, memory item, receipt, grant and schedule
unchanged on disk. Fails if any agent artefact is produced while the gate is off, or if toggling the
gate mutates or deletes stored data.

**I — Arabic parity.** For each memory intent (save, forget, inspect) and each plan intent (continue,
status, outcome query, cancel, skip, disambiguate), the Arabic form parses to the same intent and the
same captured arguments as its English counterpart, over a table that pairs them one to one. An
Arabic instruction that matches no pattern stores nothing and is refused in Arabic; the same
non-matching instruction in English is refused in English. Arabic spelling variants that differ only
by alef form, teh marbuta, alef maqsura, tatweel, diacritics or Arabic-Indic digits parse identically.
Fails if any intent parses in one language and not the other, or if a refusal appears in only one
language.

**J — iOS calendar read.** Given the iOS integration reporting full EventKit access granted, the
turn "what's on my calendar tomorrow" resolves to `calendar.list` over that date range, returns the
same result shape as the Android integration, and settles `COMPLETED` with no receipt and no grant.
Given the iOS integration reporting write-only or denied access, the same turn fails with
`PERMISSION_DENIED` and never returns a partial or empty answer presented as a result. Fails if iOS
reads return nothing while Android reads return events, or if a write-only grant is treated as
sufficient for a read.

**K — Inexact by default.** Given the Android integration reporting that the exact-alarm permission
is not held, arming any schedule requests inexact timing and reports the armed mode as inexact; the
sentence produced when the reminder is created states the tolerance; no code path requests the
exact-alarm permission, and the fake integration records zero permission requests for it. Given the
same integration reporting the permission as already granted by the user, arming requests exact
timing and the sentence says so. Fails if exact timing is requested without the permission, if the
permission is requested at any point, or if any sentence implies minute-exact firing without it.

### Device-only verification

Five things cannot be asserted in commonTest and need a short manual checklist on a physical
Android device and a physical iPhone: that an intent actually opens the target application, that a
notification is actually delivered with the app closed, that a calendar write actually lands and
reads back, that an iPhone calendar date-range read returns the same events the Android provider
returns for the same day, and that an Android reminder armed without the exact-alarm permission
fires within its disclosed tolerance rather than on the exact minute. The checklist is a required
step before the feature is called done, and each item must be verified against the shipped build
rather than a green compile — the same discipline the native bridge already demands.

## Out of Scope

- **Automatic LLM-driven memory extraction.** No model decides what is worth remembering. Memory is
  written only by an explicit, deterministically parsed instruction. This is a settled constraint,
  and it is also why memory items carry provenance rather than a model-invented confidence score.
- **GBNF or any constrained decoding.** No grammar, no JSON-schema-constrained sampling, no change to
  the Bonsai Bridge C ABI. Tool-call validity is achieved by a prompt protocol, a strict parser and a
  bounded repair ladder.
- **SQLDelight and Room.** Persistence stays JSON over Okio `FileSystem` with constructor-injected
  `(fs, rootDir)`.
- **WhatsApp attachments and voice messages.** Neither is reachable through a personal WhatsApp
  hand-off. The tool rejects them with `UNSUPPORTED_CAPABILITY` and says so.
- **Claiming a WhatsApp message was sent.** The tool prepares and hands off. No send confirmation
  exists, so none is reported.
- **WhatsApp Business API and any hosted messaging integration.**
- **Google Calendar cloud integration and OAuth.** Calendar work targets the device calendar provider
  on Android and EventKit on iOS. Account-based calendar access is not built.
- **Model-based summarisation of conversation history.** Eviction is deterministic and the plan
  state block is the summary.
- **Cold-loading the model in the background.** A scheduled trigger never loads weights.
- **WorkManager, foreground services and iOS background task scheduling.**
- **Opening another application from the background** on either platform. Intent tools are
  foreground-only, and automation containing one degrades to a reminder.
- **Parallel step execution.** Steps are strictly sequential.
- **Requesting `SCHEDULE_EXACT_ALARM`.** The app never prompts for the exact-alarm permission and
  never depends on it. Android reminders are armed inexactly with a disclosed tolerance; exact
  timing exists only when the user has granted that permission themselves in system settings.
- **Write-only EventKit access.** iOS asks for full calendar access so that reads and write
  verification behave as they do on Android. The write-only access level is never requested and is
  never accepted as a fallback.
- **Memory import, memory sync, and any cloud backup of agent data.**
- **Reading call state, call logs or notification content from other applications.**
- **Email, SMS, browser automation, file-system tools and smart-home control.** No fallback to SMS
  when WhatsApp is missing.
- **Accounts, multi-device sync and any server-side component.** The feature stays local-first.
- **Hierarchical or multi-agent planning.** One orchestrator, one plan at a time, bounded re-planning.
- **Replacing the conversation store.** Its whole-file rewrite behaviour stays as it is; the new
  stores simply do not copy it.

## Further Notes

### Risks

- **The models may not follow the protocol reliably.** The 2B and 4B Bonsai models are small, and a
  one-line JSON frame plus a compact catalogue is the cheapest possible contract, but nothing in the
  repository proves they honour it. The repair ladder and the hard caps bound the damage, and the
  plan is validated before it is persisted, so a bad plan cannot execute. The opt-in default means
  a user is never exposed to this risk without choosing to be. This is the single largest technical
  risk in the build, and the pre-implementation spike below is what measures it.
- **Greedy decoding on an Agent Turn removes sampling diversity but also removes a failure mode.**
  It can still loop; `maxTokens = 384` and the stop tag bound that.
- **The context ladder is invisible.** A device that silently halved its context will get a smaller
  budget than assumed. The halve-and-retry path covers it, at the cost of one wasted turn.
- **Contact ambiguity is common.** Names repeat, and transliteration between Arabic and Latin
  spellings will not match. The disambiguation path handles repeats; transliteration does not
  match and will surface as `NO_MATCH`. Bilingual command parsing does not extend to contact-name
  matching, which stays literal.
- **Bilingual parsing doubles the pattern surface.** Every intent must exist in both languages and
  be tested in both; a pattern added to one language without its counterpart is a parity defect, so
  the intent table and its parity matrix are the unit of change, never a single-language pattern.
- **Calendar semantics differ between the two platforms** — all-day events, time zones, recurrence
  rules and writable-calendar selection are not identical. The verification step compares only
  title, start and end, which is the honest minimum.
- **Android package visibility and iOS URL schemes can fail silently** if a query or scheme entry is
  missing, which looks exactly like "the app is not installed". The capability probes must be
  exercised on device.
- **Inexact alarms are the shipping default, and that is a disclosure obligation rather than a
  distribution risk.** The app does not request `SCHEDULE_EXACT_ALARM`, so nothing policy-sensitive
  is on the critical path; the risk is a user expecting a reminder on the exact minute, which the
  tolerance sentence exists to prevent.
- **The grant model adds a screen and a concept.** A user who never opens it should still be safe by
  default, which is why every externally visible tool asks at least once.

### Open questions

Four questions that were open when this document was first drafted are now settled and are folded
into the decisions above: iOS asks for **full EventKit access** so calendar reads match Android; the
deterministic memory and plan parsers cover **English and Arabic at parity**; Android reminders are
armed **inexactly by default** with a disclosed tolerance and never request the exact-alarm
permission; and **`agentEnabled` defaults to off**, with the assistant reached only by explicit
opt-in. None of them remains open.

One question remains, and it cannot be settled from the repository because it is empirical.

**Spike — strict-JSON tool-call reliability under greedy decoding (blocking).** This spike must be
run before the tool-calling protocol's repair-ladder bounds are fixed, and before plan-then-execute
is committed to. It is the gate on the protocol section above, not a nice-to-have measurement.

*What must be measured.* Run the shipped 2B, 4B and 9B models, each under the Agent Turn parameters
(`temperature = 0.0`, `topK = 1`, `assistantPrefix` opener, `<<END>>` stop tag, Thinking Mode off),
against a fixed set of twenty representative requests drawn from the tool catalogue — single-tool
requests, three-step multi-app requests, requests needing no tool at all, and requests whose
arguments depend on an earlier step. For each model, record: how often the strict parse succeeds on
the first attempt; how often the span-extraction rung rescues an otherwise valid payload; how often
the single repair turn rescues it; how often the turn ends in `MALFORMED_TOOL_CALL`; how often the
model emits a frame at all for a request needing no tool; and, for the planning turns, how often the
emitted plan is well-formed but wrong — a valid object naming real tools with plausible arguments
that do not match the objective. Report per model size, because the answer is expected to differ
between them.

*What decision it gates.* The bounds of the repair ladder and of plan generation: whether one repair
turn per Agent Turn is enough or whether a second is needed; whether the whole plan may be emitted in
one planning turn or must be decomposed into one tool call per turn; whether the six-Agent-Turn cap
per plan holds; and how much weight the confirmation card carries — a secondary safety net if
well-formed-but-wrong plans are rare, the primary safety mechanism if they are common.

*Fallback if reliability is poor.* The protocol degrades in a fixed order, and nothing about the
native bridge changes in any of these steps: planning is reduced to one tool call per Agent Turn with
the orchestrator sequencing the steps itself, so the model never has to produce a multi-step array;
the catalogue is narrowed per turn to the tools relevant to the current step, so the model chooses
from a shorter list; the repair allowance is spent on re-asking with the specific error rather than
on a second attempt at the same prompt; every step requires an explicit confirmation, making the
confirmation card the primary control; and the agent surface stays opt-in and off by default, with
the settings copy stating which model sizes the assistant supports. If a model size still cannot
produce a parseable call for the majority of the twenty requests, the assistant does not enable for
that model size at all — it stays a plain chat model, which is exactly the state the default-off
gate already puts every user in.

### Architecture decision records to write

Per the repository's domain-doc rules, these are hard to reverse and each needs an ADR before or
with the change, numbered from `0001` in the existing directory:

1. Prompt-level tool-call protocol with no native bridge change.
2. On-disk agent layout, atomic writes, receipts and the in-memory index.
3. Background execution policy: foreground-only intent tools and no background model load.
4. The context budget and the deterministic eviction policy.
5. The grant and authorization model.
6. The three-axis plan model: status, phase and outcome.

### Sequencing

Build in this order, because each phase is useful on its own and each one is testable before the
next begins:

0. **Reliability spike (blocking).** Run the strict-JSON tool-call reliability spike above against
   the shipped 2B, 4B and 9B models, and fix the repair-ladder bounds, the planning shape and the
   weight of the confirmation card from its result. This phase produces a measurement and a decision,
   not shipped code, and phases 1 and 3 do not start until it has produced both.
1. **Protocol and parsers.** The tool-call protocol, the parser, the repair ladder and the
   deterministic memory and plan command parsers in English and Arabic, with their tests. No side
   effects yet.
2. **Integrations with honest outcomes.** The `Tool` seam, the registry, the platform integration
   seams and the real tools, each settling with a truthful outcome and phrase. A single-step plan is
   already useful. The opt-in gate lands in this same change and never later: `agentEnabled` defaults
   to false, and every entry point introduced here and in the phases below reads it before reaching
   any agent surface.
3. **Durable plan engine.** Plan store, receipts, idempotency, the orchestrator, grants and the
   confirmation card. This is where interruption, resume and duplicate suppression land.
4. **Memory.** Store, command parser wiring, retrieval, the inspector and export.
5. **Scheduling and notifications.** Schedule store, platform schedulers armed inexactly by default
   with the tolerance disclosed in the UI, reminder and automation modes, missed handling, boot
   recovery and the notification-action entry points. No phase requests the exact-alarm permission.
6. **Context assembler and arbiter.** Budget enforcement, eviction and foreground priority. These
   can be developed earlier but must be finished before a plan and a chat turn can run together.
7. **Device verification on both platforms.** Intent firing, notification delivery, calendar
   read-back, permission flows, reboot recovery and a killed-process resume, checked against the
   shipped build.

Phase 0 is worth doing first because it is the cheapest way to discover whether the models can
follow the protocol at all — the answer fixes the repair-ladder bounds, decides whether the whole
plan may be emitted in one turn, and changes how much the rest of the design should lean on the
confirmation card. Phase 7 must also confirm the two platform facts the decisions above rest on:
that an iPhone calendar date-range read returns what Android returns for the same day under full
EventKit access, and that an Android reminder armed without the exact-alarm permission fires
within its disclosed tolerance.
