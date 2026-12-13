# Design language

Frosted glass over a soft green glow: the relay's website and the TV app look like one product.

## Where it lives

| What | File |
|---|---|
| Colours, glass, sizes: the only source | [`design/tokens.json`](../../design/tokens.json) |
| Writes each app's copy (committed) | `python3 design/generate.py` |
| Contrast and up-to-date checks | `design/tests/`, part of `scripts/test.sh` |
| Website | `apps/relay/src/pages/styles.ts` on `src/generated/tokens.ts` |
| TV app | `TvUi`, `Glass` on the generated `Tokens`; drawables on the generated `res/values/colors.xml` |
| Name and prices | `apps/relay/src/pages/brand.ts` |

To change a colour: edit `tokens.json`, run `generate.py`, run `scripts/test.sh`, commit all of it. Never write a colour
in an app. Exceptions: the QR code's card is pure white, so that phones can scan it, and the notification icon is a
white mask (Android tints it).

## Layers, back to front

1. **Backdrop**: `bg` with three large, soft glows (`glow-1` teal, `glow-2` blue-green, `glow-3` leaf). Fixed: content
   scrolls over it. Nothing else is decorative.
2. **Glass** (`glass`): cards and bars. The backdrop shows through blurred. A hairline goes from `glass-edge` at the top
   to `glass-edge-low` at the bottom, with a faint `glass-sheen` at the top, as if lit from above.
3. **Raised** (`glass-raised`): what sits on a pane: fields, chips, quiet buttons. A plain tint, never a second blur.
4. **Solid**: the main action (`primary`), warnings (`error-container`), and the focused control on TV.

`surface` is the opaque stand-in for glass, where blur is missing or the person asked for less transparency.

## Rules

- Glass never sits on glass. One pane, then raised tints on it.
- Straight on the backdrop, `glass-raised` carries only `text`: `muted`, `primary` and `error` are too dim there. Use
  `glass` under those.
- Meaning never depends on glass or colour alone: signs differ in shape, buttons say what they do.
- Warnings are solid, so they stand out from the glass.
- Text is at least 4.5:1 wherever the glows fall; `design/tests` checks every overlap.
- On TV every control at rest is dark, so the one light control is the focused one.
- Motion only answers the person (hover, focus). Reduced-motion settings turn it off.

## How each app draws it

- **Website**: `backdrop-filter` on bars and cards only, never on rows inside one. Without support for it, or with
  `prefers-reduced-transparency`, panes are `surface`. Follows the system's light or dark theme.
- **TV app**: dark only. The backdrop is drawn once into a small bitmap, the window's background. Panes are plain
  translucent tints with the sheen and the edge: the glows are so soft that blurring them would not show.
