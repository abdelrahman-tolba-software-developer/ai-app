# 0003 — Background execution policy: foreground-only intent tools, no background model load

**Status:** Accepted
**Date:** 2026-12-18

## Context

- Every tool this build adds reaches another application: the dialler, WhatsApp, Maps, the calendar
  provider, the notification shade. On both platforms an app in the background may not start another
  app — Android restricts background activity launches and iOS forbids them outright.
- The engine decodes on a single permit and `cancel()` acts on one shared native handle
  (`LlamaLlmEngine`), and model weights are multi-gigabyte files loaded through `AppGraph`'s
  model-loading path.
- The repository today has no WorkManager, no `Service`, no `BroadcastReceiver`, no `Provider` and no
  notification usage; the manifest declares only `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`
  and TTS/recognition `<queries>`.
- Android alarms do not survive a reboot; iOS local notifications do. iOS delivers no callback for a
  notification missed while the device was off.
- Android's `SCHEDULE_EXACT_ALARM` is a permission the app would have to request; requesting it puts a
  policy-sensitive permission on the critical path for a feature that does not need it.
- `AlarmManager` inexact alarms are batched by the system, so delivery can be about fifteen minutes
  late and longer while the device is dozing.

## Decision

We will run every tool that opens another application in the foreground only, on both platforms, and
we will never load model weights from a background trigger.

- **Foreground-only intent tools.** Every tool that opens an application declares
  `backgroundCapable = false`. A plan step needing an app switch while the app is backgrounded parks
  the plan at `WAITING_FOR_USER` / `AWAITING_FOREGROUND` and offers "Run now" rather than failing or
  pretending.
- **No background model load.** A scheduled trigger never calls the model-loading path. If an
  automation needs reasoning and the model is not warm, that occurrence degrades to `REMINDER` mode.
- **Automation gates.** An automation fires only when all three hold: every step's tool is
  `backgroundCapable`; the grant is still valid for every externally visible step; the model is
  already warm, or no step needs inference. If any gate fails, the occurrence degrades to a reminder
  with "Run now" and "Dismiss", and the downgrade is reported.
- **Missed occurrences are surfaced, never fired late.** An `ACTIVE` schedule more than 60 seconds
  past its next fire time — plus the disclosed inexact tolerance — is marked `MISSED` and surfaced
  exactly once; an automation that missed its window by more than 15 minutes is never fired late.
- **Android mechanics.** Time triggers are armed with `AlarmManager` as an inexact
  allow-while-idle alarm by default. The app never requests `SCHEDULE_EXACT_ALARM` and never treats
  its absence as degraded; `setExactAndAllowWhileIdle` is used only when the platform reports the
  permission already held because the user granted it in system settings. A boot receiver and app
  start re-arm active schedules. Delivery runs in a broadcast receiver with a bounded coroutine.
- **iOS mechanics.** Reminder mode is a `UNCalendarNotificationTrigger` (repeating for a recurring
  schedule) and snooze is a `UNTimeIntervalNotificationTrigger`; the app reconciles missed
  occurrences on next foreground.
- **Foreground priority.** The Inference Arbiter owns the single permit: a background Agent Turn
  never starts while a foreground turn is active or queued, and a running background inference may be
  cancelled only before a tool call is parsed and before any receipt is written. Once a tool is
  dispatched the background turn is never cancelled.

## Consequences

- This constrains the `Tool` interface's `backgroundCapable` property, `agent/platform`'s scheduler
  and notifier seams, the Android manifest and boot receiver, and the iOS notification registration.
- "Keeps working when the app is closed" is deliberately narrowed: unattended work is limited to
  tools that need no app switch and no cold model, and everything else becomes a reminder the user
  taps. The assistant says so rather than doing less than it promised.
- Reminder precision on Android is inexact by default, which is a disclosure obligation: the
  tolerance must be stated on the creation confirmation card, on the schedule row, and in the
  sentence reporting that a reminder was set.
- Not requesting `SCHEDULE_EXACT_ALARM` keeps a policy-sensitive permission off the critical path, at
  the cost of never promising minute-exact firing unless the user granted that permission themselves.
- Foreground priority means a long background step that has already dispatched makes a foreground
  turn wait, visibly, with the remaining wall-clock cap shown.
- **Left open:** the spec does not decide what happens to a `MISSED` automation whose plan template
  is still valid hours later beyond the 15-minute rule, nor how a schedule armed on a device that
  later loses the exact-alarm permission re-reports its timing mode. Both remain undecided.

## Alternatives considered

- **WorkManager or another periodic work scheduler.** Rejected: its periodic floor and constraint
  model buy nothing for a single time trigger, and it would add an Android-only dependency to a
  shared module for that.
- **A foreground service.** Rejected: it would hold a persistent notification and a warm
  multi-gigabyte model to act on behalf of a user who is not looking, for work that is mostly
  intent hand-offs.
- **iOS background task scheduling (`BGTaskScheduler`).** Rejected: it is throttled, it cannot open
  another app, and it must not load a model.
- **Cold-loading model weights inside a background worker.** Rejected: it is a kill risk and a
  battery cost that a notification does not justify.
- **Requesting `SCHEDULE_EXACT_ALARM` for precise reminders.** Rejected: precision is not needed for
  a reminder, the permission is policy-sensitive, and the app can honour the permission when the
  user grants it themselves.
- **Firing a missed automation late.** Rejected: acting on stale timing is worse than asking.

## References

- `docs/specs/agentic-assistant.md` — "Concurrency policy and the Inference Arbiter", "Scheduling and
  background execution", "Android and iOS parity", "Out of Scope"
- `shared/src/commonMain/kotlin/com/bonsai/chat/engine/LlamaLlmEngine.kt` (single inference permit)
- `shared/src/commonMain/kotlin/com/bonsai/chat/agent/tools/Tool.kt`
- `docs/adr/0005-grant-and-authorization-model.md` (the grant gate an automation must re-validate)
