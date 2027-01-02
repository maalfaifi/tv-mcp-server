# Design language

Frosted glass over soft green glow: relay website and TV app look like one product.

## Where it lives

| What | File |
|---|---|
| Colours, glass, sizes: only source | [`design/tokens.json`](../../design/tokens.json) |
| Writes each app's copy (committed) | `python3 design/generate.py` |
| Contrast + up-to-date checks | `design/tests/`, part of `scripts/test.sh` |
| Website | `apps/relay/src/pages/styles.ts` on `src/generated/tokens.ts` |
| Details card in AI apps | `apps/relay/src/pages/details-card.ts` on the same tokens |
| TV app | `TvUi`, `Glass` on generated `Tokens`; drawables on generated `res/values/colors.xml` |
| Name and prices | `apps/relay/src/pages/brand.ts` |
| Logo files (mark, app icons; SVG generated, PNG by `design/icons/render.sh`) | [`design/icons/`](../../design/icons/) |

Change a colour: edit `tokens.json`, run `generate.py`, run `scripts/test.sh`, commit all. Never write a colour in an
app. Exceptions: QR code's card pure white (phones scan it); notification icon white mask (Android tints it).

## Layers, back to front

1. **Backdrop**: `bg` + soft glows (`glow-1` teal, `glow-2` blue-green, `glow-3` leaf) placed behind glass, not across the
   page; they scroll with it. Site home: hero TV lights the room, each section gets one small light behind its cards,
   gaps stay plain `bg`. Other pages: one glow at the top. Nothing else decorative.
   Illustration icons (landing tiles) take `accent` with an `accent-glow` halo: `primary` lifted in light, where the deep
   teal reads heavy at that size; same as `primary` in dark.
2. **Glass** (`glass`): cards, bars. Backdrop shows through blurred. Hairline from `glass-edge` at top to
   `glass-edge-low` at bottom, faint `glass-sheen` at top, as if lit from above.
3. **Raised** (`glass-raised`): what sits on a pane: fields, chips, quiet buttons. Plain tint, never a second blur.
4. **Solid**: main action (`primary`), warnings (`error-container`), focused control on TV.

Corners: panes, fields, warnings squircle (`corner-shape: squircle`, radius × 2.5-3) where browser supports it; else plain
round (`r-card`, `r-field`). Pills and circles stay round.

`surface` = opaque stand-in for glass, where blur is missing or person asked for less transparency.

## Rules

- Glass never on glass. One pane, then raised tints on it.
- Straight on backdrop, `glass-raised` carries only `text`: `muted`, `primary`, `error` too dim there. Use `glass`
  under those.
- Meaning never depends on glass or colour alone: signs differ in shape, buttons say what they do.
- Warnings solid, to stand out from glass.
- Text at least 4.5:1 wherever glows fall; `design/tests` checks every overlap.
- On TV every control at rest is dark: the one light control is the focused one.
- Motion only answers the person (hover, focus). One exception: landing page's scene (`src/pages/hero.ts`), with pause
  button. Reduced-motion settings turn all of it off.

## How each app draws it

- **Website**: `backdrop-filter` on bars and cards only, never rows inside one. Without support, or with
  `prefers-reduced-transparency`, panes are `surface`. Follows system light/dark theme.
- **Details card**: one solid `surface` with an `outline` edge, no glass: there is no backdrop of ours in an AI app.
  Follows the light/dark theme that app reports.
- **TV app**: dark only. Backdrop drawn once into small bitmap, window's background. Panes: plain translucent tints
  with sheen + edge; glows so soft blurring them wouldn't show.
