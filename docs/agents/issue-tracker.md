# Issue tracker

This repository tracks work as **GitHub Issues** on
[`abdelrahman-tolba-software-developer/ai-app`](https://github.com/abdelrahman-tolba-software-developer/ai-app)
(remote `origin`, default branch `main`).

**PRs as a request surface: OFF.** Pull requests are a delivery surface only. Requests,
bugs, and work items are filed as issues; an agent must never treat an open PR body or
review comment as a ticket.

## Tooling

All tracker operations go through the `gh` CLI. Always pass `--repo` explicitly so a
command cannot resolve against a different checkout:

```
REPO=abdelrahman-tolba-software-developer/ai-app
```

`gh` is installed at `/opt/homebrew/bin/gh` (version 2.96.0) but is **currently
unauthenticated** — `gh auth status` reports "You are not logged into any GitHub
hosts". Any write command (create, edit, label) fails until someone runs
`gh auth login`. Read commands that hit the API also require auth. If a command fails
with an auth error, stop and report it rather than falling back to another mechanism.

## Commands

**List** open issues:

```sh
gh issue list --repo abdelrahman-tolba-software-developer/ai-app --state open --limit 50
```

Filter by label when triaging:

```sh
gh issue list --repo abdelrahman-tolba-software-developer/ai-app --state open --label needs-triage --limit 50
```

**Create** an issue (new work always lands in `needs-triage`):

```sh
gh issue create --repo abdelrahman-tolba-software-developer/ai-app \
  --title "<short imperative title>" \
  --body "<problem, reproduction or acceptance criteria>" \
  --label needs-triage
```

**View** one issue with its full discussion:

```sh
gh issue view <number> --repo abdelrahman-tolba-software-developer/ai-app --comments
```

**Label** an issue — move it between triage roles by adding the new label and removing
the old one in a single edit:

```sh
gh issue edit <number> --repo abdelrahman-tolba-software-developer/ai-app \
  --add-label ready-for-agent --remove-label needs-triage
```

List the labels that exist on the repo (the canonical set is in `triage-labels.md`):

```sh
gh label list --repo abdelrahman-tolba-software-developer/ai-app --limit 100
```

## Conventions

- One issue per request; reference the issue number in the branch and PR description.
- Do not create labels that are not in `triage-labels.md` without an explicit instruction.
- Do not close issues as a side effect of a failed run; report the blocker instead.
