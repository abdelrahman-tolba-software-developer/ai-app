# Architecture Decision Records

This directory holds the ADRs for this repository: one file per decision that was hard to
reverse. When to write one, and what does *not* belong here, is defined in
`docs/agents/domain.md`.

There are no ADRs yet. Add the first one as `0001-…`.

## Numbering

- Sequential, zero-padded to four digits, starting at `0001`. Numbers are never reused and
  never renumbered — a superseded ADR keeps its number.
- File name: `NNNN-kebab-case-title.md`, e.g. `0001-hand-wired-app-graph.md`.
- Take the next free number by listing the directory; do not renumber existing files to
  close gaps.

## Format

Each ADR is a short Markdown file with exactly these sections, in this order:

```markdown
# NNNN — <Title>

**Status:** Proposed | Accepted | Superseded by NNNN | Deprecated
**Date:** YYYY-MM-DD

## Context

What forced a decision: the constraints, the forces in tension, and what was true at the
time. Facts only — no narrative.

## Decision

The decision, stated in the active voice: "We will …". One decision per ADR.

## Consequences

What becomes easier, what becomes harder, and what is now constrained or out of bounds.
Include the costs accepted, not just the benefits.
```

Optional trailing sections are allowed when they carry real content: `## Alternatives
considered` (with the reason each was rejected) and `## References` (issues, files, prior
ADRs).

## Rules

- **One decision per file.** If a change contains two decisions, write two ADRs.
- **Append-only.** To change a decision, write a new ADR that supersedes the old one and set
  the old one's status to `Superseded by NNNN`. Never edit a recorded decision's Context or
  Decision after it has been accepted.
- **Record the trade-off, not the victory.** A reader must be able to see what was given
  up and which alternatives were rejected, and why.
- **Link from the code.** If the decision constrains a specific file or symbol, name that
  path in `## Consequences` so the next reader can find it.
- **Keep it short.** One page. An ADR is not a design doc, a task list, or a status report.
