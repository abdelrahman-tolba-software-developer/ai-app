---
name: "Lumi Companion System"
description: "Warm, tactile light-mode design system for Lumi, a local-first mobile AI agent assistant combining chat, voice, and autonomous email, calendar, and device tasks."
---

## Overview

Lumi is a personal, local-first AI agent assistant designed for mobile devices. Rather than feeling like a cold developer terminal or a generic dark-mode sci-fi orb, Lumi pairs an approachable anime companion presence with calm, editorial clarity. The interface uses warm ivory paper surfaces, deep espresso ink, periwinkle-indigo primary actions, and butter-gold highlights drawn directly from the companion's wardrobe.

The visual language balances **warmth** and **precision**: conversational and voice moments feel human and unhurried, while local task execution cards (email triage, calendar scheduling, and local file or system automation) present structured, verifiable actions with clear human-in-the-loop approval.

## Colors

The palette anchors on a warm ivory surface (`#FFF8F5`) and deep espresso-charcoal ink (`#1F1B17`) for effortless mobile readability. Deep cobalt-indigo (`#223576`) drives primary actions and active states, while butter-gold (`#FDD58B` / `#775A1C`) highlights companion presence, voice warmth, and priority badges. Semantic status tokens (`success`, `warning`, `error`) are reserved strictly for local task execution states and never used decoratively.

```yaml
colors:
  success: "#1E6F4A"
  on-success: "#FFFFFF"
  success-container: "#D3F4E2"
  on-success-container: "#0B3D26"
  warning: "#9A5B00"
  on-warning: "#FFFFFF"
  warning-container: "#FFE8C2"
  on-warning-container: "#4D2C00"
  light:
    primary: "#223576"
    on-primary: "#FFFFFF"
    primary-container: "#3B4D8F"
    on-primary-container: "#FFFFFF"
    secondary: "#775A1C"
    on-secondary: "#FFFFFF"
    secondary-container: "#FDD58B"
    on-secondary-container: "#412D00"
    tertiary: "#612B09"
    on-tertiary: "#FFFFFF"
    tertiary-container: "#7D411E"
    on-tertiary-container: "#FFFFFF"
    error: "#BA1A1A"
    on-error: "#FFFFFF"
    error-container: "#FFDAD6"
    on-error-container: "#93000A"
    background: "#FFF8F5"
    on-background: "#1F1B17"
    surface: "#FFF8F5"
    surface-dim: "#E2D8D2"
    surface-bright: "#FFF8F5"
    surface-container-lowest: "#FFFFFF"
    surface-container-low: "#FCF2EB"
    surface-container: "#F6ECE5"
    surface-container-high: "#F1E6E0"
    surface-container-highest: "#EBE1DA"
    on-surface: "#1F1B17"
    surface-variant: "#E2E1EE"
    on-surface-variant: "#454650"
    outline: "#757681"
    outline-variant: "#C5C5D2"
    inverse-surface: "#352F2B"
    inverse-on-surface: "#F9EFE8"
    inverse-primary: "#B7C4FF"
  dark:
    primary: "#B7C4FF"
    on-primary: "#172B6C"
    primary-container: "#3B4D8F"
    on-primary-container: "#FFFFFF"
    secondary: "#E8C179"
    on-secondary: "#412D00"
    secondary-container: "#5F4506"
    on-secondary-container: "#FFDEA5"
    tertiary: "#FFB691"
    on-tertiary: "#542101"
    tertiary-container: "#7D411E"
    on-tertiary-container: "#FFDBCB"
    error: "#FFB4AB"
    on-error: "#690005"
    error-container: "#93000A"
    on-error-container: "#FFDAD6"
    background: "#17130F"
    on-background: "#EBE1DA"
    surface: "#17130F"
    surface-dim: "#17130F"
    surface-bright: "#3E3834"
    surface-container-lowest: "#110D0A"
    surface-container-low: "#1F1B17"
    surface-container: "#231F1B"
    surface-container-high: "#2E2925"
    surface-container-highest: "#393430"
    on-surface: "#EBE1DA"
    surface-variant: "#454650"
    on-surface-variant: "#C5C5D2"
    outline: "#8F909B"
    outline-variant: "#454650"
    inverse-surface: "#EBE1DA"
    inverse-on-surface: "#352F2B"
    inverse-primary: "#495B9D"
```

## Typography

**Red Hat Display** brings geometric clarity to greetings, briefing titles, and voice transcripts. **Commissioner** handles all conversational messages, email summaries, and UI controls with clean humanist legibility at mobile sizes. **Spline Sans Mono** renders local command paths, model latency, and file-system task logs. On mobile screens (`390px`), always use the `-mobile` tokens for display levels.

```yaml
typography:
  display-lg:
    fontFamily: "Red Hat Display"
    fontSize: 40px
    fontWeight: 700
    lineHeight: 46px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Red Hat Display"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.3px
  headline-lg:
    fontFamily: "Red Hat Display"
    fontSize: 24px
    fontWeight: 600
    lineHeight: 30px
    letterSpacing: -0.2px
  headline-md:
    fontFamily: "Red Hat Display"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 26px
    letterSpacing: -0.1px
  title-md:
    fontFamily: "Red Hat Display"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  body-lg:
    fontFamily: "Commissioner"
    fontSize: 16px
    fontWeight: 400
    lineHeight: 24px
    letterSpacing: 0px
  body-md:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  label-lg:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.1px
  label-sm:
    fontFamily: "Commissioner"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.2px
  mono-sm:
    fontFamily: "Spline Sans Mono"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 18px
    letterSpacing: 0px
```

## Layout & Spacing

The mobile layout uses a **Fluid Single-Column Grid** (`390px` base viewport) with `16px` horizontal page margins and an `8px` base rhythm (`4px` half-step for compact badge and icon alignment). Sticky headers and bottom navigation/composer docks sit cleanly above scrolling content with matching safe-area padding so nothing is obscured.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 12px
  gutter-lg: 16px
  gutter-xl: 24px
  section: 28px
  page-margin: 16px
```

## Elevation & Depth

Hierarchy relies on **tonal surface layering** rather than heavy drop shadows. The base canvas sits on `surface` (`#FFF8F5`), grouped cards rest on `surface-container-low` (`#FCF2EB`) or `surface-container-lowest` (`#FFFFFF`), and interactive tool-approval cards use a crisp `1px` `outline-variant` border with subtle tonal lift. Floating voice controls and bottom composer bars use a soft, warm-tinted shadow without heavy blur.

## Shapes

Corners are friendly and approachable without feeling bubbly. Cards and chat bubbles use `16px` (`lg`) or `20px` (`xl`), inner action chips and nested previews step down to `12px` (`md`), and pills, avatars, and voice waveform buttons use `full` (`9999px`).

```yaml
rounded:
  sm: 8px
  DEFAULT: 12px
  md: 12px
  lg: 16px
  xl: 20px
  full: 9999px
```

## Motion & Micro-interaction

Motion feels responsive and calm. Button presses and chip toggles respond within `120ms`, while voice waveform bars and drawer transitions decelerate smoothly over `240ms`. Decorative pulsing dots are avoided; motion is reserved for active voice listening, streaming replies, and local task progress.

```yaml
motion:
  state-change:
    duration: 120ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 240ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 160ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tone of voice:** Warm, capable, concise. Lumi speaks like a thoughtful executive partner ("I drafted a reply to Sarah and cleared your 2:00 PM conflict" rather than "Processing request...").
- **Capitalisation:** Sentence case for all headings, chat prompts, and button labels.
- **Button and action labels:** Action-oriented verb phrases (`Send draft`, `Approve script`, `Join meeting`, `Review 3 emails`), never vague labels like `OK` or `Submit`.
- **Local transparency:** Local tasks always show the exact tool or folder path in `mono-sm` and require explicit user confirmation before destructive or external actions.
- **Numbers & dates:** Use `tabular-nums` for all timestamps, meeting times, and local CPU/memory or task duration figures.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Input Field** → `@components/input-field.html` — `input-field-text`, `input-field-icon`
- **Typography** → `@components/typography.html` — `typography-display`, `typography-body`, `typography-label`
