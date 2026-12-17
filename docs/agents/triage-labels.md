# Triage labels

Five canonical triage roles. For each role the GitHub label string is **exactly the role
name** — no prefixes, no colour-derived aliases.

| Role | Label | Meaning |
|---|---|---|
| Needs triage | `needs-triage` | Newly filed and not yet assessed. Every new issue starts here. |
| Needs info | `needs-info` | Blocked on a fact only the reporter or a human can supply (reproduction, device, expected behaviour). |
| Ready for agent | `ready-for-agent` | Assessed, unambiguous, and safe to hand to an agent: scope, acceptance criteria and affected paths are known. |
| Ready for human | `ready-for-human` | Assessed, but requires human judgement or access (product decision, credentials, device-only verification, irreversible action). |
| Won't fix | `wontfix` | Deliberately declined; closed with a reason. Not a failure state. |

## Rules

- An issue carries at most one state label from this set at a time; switching state means
  adding the new label and removing the old one in a single `gh issue edit`
  (see `issue-tracker.md`).
- `needs-triage` → `ready-for-agent` or `ready-for-human` requires that the issue has been
  read and its scope is decidable; if it is not, it moves to `needs-info` instead.
- `wontfix` is terminal: the issue is closed with the reason recorded in a comment.
- These are the only labels triage may apply. Do not invent labels; ask first.

## Setup

If a label is missing on the repo, create it with `gh` — the name must match the table
exactly:

```sh
gh label create needs-triage --repo abdelrahman-tolba-software-developer/ai-app \
  --description "Newly filed, not yet assessed"
```

Repeat for `needs-info`, `ready-for-agent`, `ready-for-human` and `wontfix`.
