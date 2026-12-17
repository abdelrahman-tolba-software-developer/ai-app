# Domain docs

This repository uses the **single-context** domain-doc layout. There is one bounded
context (the app itself), so there is one glossary and one ADR directory:

```
GLOSSARY.md        # repo root — shared vocabulary
docs/adr/          # architecture decision records
```

Do not create per-module glossaries or per-module ADR folders. If a second bounded context
ever appears, that is itself a decision — record it as an ADR before splitting the layout.

## When to read

- **Before naming anything** — read `GLOSSARY.md` and use its terms verbatim in code,
  comments, issues, PRs and commit messages. If a concept you need is absent, add it in
  the same change rather than coining a synonym.
- **Before changing structure** — skim `docs/adr/` for decisions that constrain the area
  you are touching (the native boundary, persistence format, inference serialization,
  platform tuning). A change that contradicts a recorded decision must say so explicitly
  and either supersede the ADR or be reconsidered.
- **When an issue or review uses an unfamiliar word** — check the glossary before assuming
  it is a new concept.

## When to write an ADR

Write an ADR in `docs/adr/` when a decision is **hard to reverse**: undoing it would cost a
migration, a data or file-format change, a native rebuild, or an API break. The rule of
thumb: *if a future reader would ask "why is it like this?" and the answer is not obvious
from the code, it belongs in an ADR.*

Examples of the shape of thing that qualifies:

- the C ABI in `native/bridge/bonsai_bridge.h` and what may change it
- the on-disk layout (`settings.json`, `conversations/`, `download.state.json`) and its
  serialization options
- the decision to hand-wire `AppGraph` instead of adopting a DI framework
- the llama.cpp pin and the stock → PrismML fork upgrade gate (`native/PIN.md`)
- inference serialization (one decode at a time) and context-window policy

Do **not** write an ADR for reversible, local choices: naming, formatting, a helper
extraction, a refactor inside one file. Those live in the code and the commit message.

### Hard-to-reverse means an ADR

If a decision is hard to reverse, an ADR is required *before or with* the change — not
retrofitted after the fact. A decision that is easy to reverse stays out of `docs/adr/`.
When in doubt, prefer recording: an unnecessary ADR costs one file; a missing one costs a
rewrite.

## Rules for the glossary

- One term per heading, one or two lines of definition, no implementation essays.
- Define only terms that exist in the code today. Do not pre-register aspirational names.
- Keep the term's spelling identical to the code symbol or user-facing string it names.
- Update or delete an entry in the same change that renames or removes the concept.

## Rules for ADRs

- Numbered, one file per decision, format and numbering convention documented in
  `docs/adr/README.md`.
- An ADR is append-only: to change a decision, add a new ADR that supersedes the old one
  and update the old one's status. Never rewrite history.
- An ADR records the decision, its rationale and its consequences — not a task list and
  not a status report.
