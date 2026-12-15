// The pages' only stylesheet (/app.css). Colours and glass come from design/tokens.json (generated); what each layer
// means: docs/reference/design-language.md. Spacing steps are 8px. Mobile first; `wide` pages gain columns.
import { TOKENS_CSS } from "../generated/tokens";

/** Every frosted pane. Never put one inside another: what sits on a pane is tinted `--glass-raised`. */
const GLASS = ".bar, .card, .rail";

export const STYLES = `${TOKENS_CSS}
/* No blur, or less transparency asked for: opaque panes. */
@supports not ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px))) { :root { --glass: var(--surface); } }
@media (prefers-reduced-transparency: reduce) { :root { --glass: var(--surface); } }

/* Base */
*, ::before, ::after { box-sizing: border-box; }
html { -webkit-text-size-adjust: 100%; text-size-adjust: 100%; }
body { margin: 0; min-height: 100vh; display: flex; flex-direction: column; font: 1rem/1.5 system-ui, -apple-system, "Segoe UI", sans-serif; color: var(--text); background: var(--bg); overflow-wrap: anywhere; }
h1, h2, h3, p, ul, ol, dl, dd { margin: 0; }
ul, ol { padding: 0; list-style: none; }
h1 { font-size: 2rem; line-height: 1.2; font-weight: 500; letter-spacing: -.02em; text-wrap: balance; }
h2 { font-size: 1.375rem; line-height: 1.3; font-weight: 500; letter-spacing: -.01em; }
h3 { font-size: 1rem; font-weight: 600; }
a { color: var(--primary); text-underline-offset: .2em; }
strong { font-weight: 600; }
code { font: .925em/1.4 ui-monospace, Menlo, Consolas, monospace; }
svg { display: block; }
:focus-visible { outline: 3px solid var(--primary); outline-offset: 2px; }
[id] { scroll-margin-top: 24px; }
.icon { flex: none; width: 24px; height: 24px; fill: none; stroke: currentColor; stroke-width: 1.75; stroke-linecap: round; stroke-linejoin: round; }
.muted { color: var(--muted); font-size: .9375rem; }
.lead { color: var(--muted); font-size: 1.125rem; }

/* Backdrop: light placed behind the glass, not a wall of colour. Scrolls with the page. Other pages: one glow at the top,
   behind their first panes. Home: the hero's TV lights the room, and each section below gets its own small light behind
   its cards; the gaps between stay plain \`bg\`. */
body { position: relative; }
/* Lights reach past the window edge. Clip on body, not only html: mobile browsers widen the page to fit content
   that only the root clips, which lets it scroll sideways. */
html, body { overflow-x: clip; }
body::before { content: ""; position: absolute; z-index: -1; inset: 0 0 auto; height: 100vh; pointer-events: none; background: radial-gradient(70vmax 50vmax at 15% 0%, var(--glow-1), transparent 70%), radial-gradient(60vmax 50vmax at 100% 10%, var(--glow-2), transparent 70%); }
body:has(.hero)::before { display: none; }
.hero, .block { position: relative; }
.hero::before, .block::before { content: ""; position: absolute; z-index: -1; pointer-events: none; }
/* The hero light dissolves at its sides and bottom: on wide screens its box ends inside the window and would show an edge. */
.hero::before { -webkit-mask: linear-gradient(90deg, transparent, var(--text) 25%, var(--text) 75%, transparent), linear-gradient(var(--text) 60%, transparent); -webkit-mask-composite: source-in; mask: linear-gradient(90deg, transparent, var(--text) 25%, var(--text) 75%, transparent) intersect, linear-gradient(var(--text) 60%, transparent); }
.hero::before { inset: -30% -15% -25% -10%; background: radial-gradient(30% 40% at 50% 76%, var(--glow-1), transparent), radial-gradient(44% 48% at 50% 76%, var(--glow-1), transparent), radial-gradient(30% 30% at 92% 32%, var(--glow-2), transparent), radial-gradient(30% 34% at 12% 20%, var(--glow-3), transparent); }
.block::before { inset: 15% 5% -5%; background: radial-gradient(closest-side, var(--glow-2), transparent); }
.block:nth-of-type(3n+3)::before { background: radial-gradient(closest-side, var(--glow-1), transparent); }
.block:nth-of-type(3n+4)::before { background: radial-gradient(closest-side, var(--glow-3), transparent); }

/* Glass. The hairline is a masked layer: a gradient border cannot follow round corners. The real border is for forced colours. */
:where(${GLASS}) { position: relative; border: 1px solid transparent; border-radius: var(--r-card); background: linear-gradient(var(--glass-sheen), transparent 6rem) border-box var(--glass); box-shadow: 0 8px 32px var(--glass-shadow); -webkit-backdrop-filter: blur(var(--blur)) saturate(1.4); backdrop-filter: blur(var(--blur)) saturate(1.4); }
:where(${GLASS})::after { content: ""; position: absolute; inset: -1px; padding: 1px; border-radius: inherit; background: linear-gradient(var(--glass-edge), var(--glass-edge-low)); -webkit-mask: linear-gradient(var(--text) 0 0) content-box, linear-gradient(var(--text) 0 0); -webkit-mask-composite: xor; mask: linear-gradient(var(--text) 0 0) content-box exclude, linear-gradient(var(--text) 0 0); pointer-events: none; }
/* Squircle corners where the browser has them (Apple-like continuous curve). A squircle reads tighter than a circle arc of
   the same radius, so the radius grows with it. Others keep plain round corners. */
@supports (corner-shape: squircle) {
  :where(${GLASS}), :where(${GLASS})::after, input, select, .check, .url, .warning { corner-shape: squircle; }
  :where(${GLASS}), .warning { border-radius: calc(var(--r-card) * 3); }
  input, select, .check, .url { border-radius: calc(var(--r-field) * 2.5); }
}
@media (forced-colors: active) {
  body::before, .hero::before, .block::before, :where(${GLASS})::after { display: none; }
  :where(${GLASS}) { background-image: none; }
}

/* Buttons and fields */
button, .btn { display: inline-flex; align-items: center; justify-content: center; gap: 8px; min-height: 48px; padding: 8px 24px; border: 1px solid var(--outline); border-radius: 999px; background: var(--glass-raised); color: var(--primary); font: inherit; font-weight: 600; line-height: 1.25; text-align: center; text-decoration: none; overflow-wrap: normal; cursor: pointer; transition: background-color .15s, border-color .15s; }
button:hover, .btn:hover { border-color: currentColor; }
button:active, .btn:active { background: color-mix(in srgb, currentColor 14%, transparent); }
.primary { border-color: transparent; background: var(--primary); color: var(--on-primary); }
.primary:hover { border-color: transparent; background: color-mix(in srgb, var(--primary) 90%, var(--text)); }
.primary:active { background: color-mix(in srgb, var(--primary) 80%, var(--text)); }
.danger { color: var(--error); }
.full { width: 100%; }
button:disabled { opacity: .6; cursor: default; }
label, .label { display: block; margin-bottom: 8px; font-size: .9375rem; font-weight: 500; }
input, select { width: 100%; min-height: 48px; padding: 8px 16px; border: 1px solid var(--muted); border-radius: var(--r-field); background: var(--glass-raised); color: var(--text); font: inherit; }
option { background: var(--surface); } /* the popup list has no glass behind it */
input::placeholder { color: var(--muted); opacity: 1; }
input:focus-visible { outline-offset: -1px; }
input.code-input { min-height: 72px; font: 600 1.75rem/1.2 ui-monospace, Menlo, Consolas, monospace; letter-spacing: .15em; text-align: center; text-transform: uppercase; }
.check { display: flex; gap: 16px; align-items: flex-start; margin: 0; padding: 16px; border-radius: var(--r-field); background: var(--glass-raised); font-size: 1rem; cursor: pointer; }
.check input { flex: none; width: 24px; min-height: 24px; margin: 0; accent-color: var(--primary); }
.field-row { display: flex; flex-wrap: wrap; gap: 8px; }
.field-row input:not([type="hidden"]) { flex: 1 1 12rem; width: auto; min-width: 0; }
summary { display: flex; align-items: center; min-height: 48px; color: var(--primary); font-weight: 600; cursor: pointer; }
summary::-webkit-details-marker { display: none; }
summary::after { content: ""; width: 8px; height: 8px; margin: -4px 8px 0 12px; border: solid currentColor; border-width: 0 2px 2px 0; transform: rotate(45deg); }
details[open] > summary::after { margin-top: 4px; transform: rotate(225deg); }

/* Shell */
main, footer { width: 100%; margin: 0 auto; padding: 8px 16px; }
.bar, footer { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 0 8px; max-width: 76rem; }
.bar { width: calc(100% - 32px); margin: 16px auto 0; padding: 8px 8px 8px 16px; }
.brand { display: inline-flex; align-items: center; gap: 8px; min-height: 48px; color: var(--text); font-size: 1.125rem; font-weight: 600; letter-spacing: -.01em; text-decoration: none; white-space: nowrap; }
.brand svg { width: 32px; height: 32px; }
.bar nav, footer nav { display: flex; align-items: center; gap: 4px; white-space: nowrap; }
.bar nav a:not(.btn), footer a { display: inline-flex; align-items: center; min-height: 48px; padding: 0 8px; border-radius: 999px; color: var(--muted); font-size: .9375rem; font-weight: 500; text-decoration: none; }
.bar nav a:not(.btn):hover, footer a:hover, .bar [aria-current]:not(.btn) { color: var(--text); }
.bar nav a:not(.btn):hover, footer a:hover { background: var(--glass-raised); }
.bar .btn { min-height: 44px; padding: 8px 16px; font-size: .9375rem; }
.bar nav a.setup-link { display: none; }
main { flex: 1; padding-top: 24px; padding-bottom: 64px; }
.focus { display: grid; grid-template-columns: minmax(0, 1fr); align-content: start; gap: 24px; max-width: 32rem; }
.read { max-width: 46rem; }
.wide { max-width: 76rem; }
footer { color: var(--muted); font-size: .9375rem; }
#status { position: fixed; z-index: 1; left: 50%; bottom: 24px; width: max-content; max-width: calc(100vw - 32px); transform: translateX(-50%); border-radius: var(--r-field); background: var(--text); color: var(--bg); }
#status:not(:empty) { padding: 12px 24px; }

/* Shared pieces */
.card { padding: 24px; }
.focus .card, .focus form, .auth .card { display: grid; gap: 16px; }
.focus .card > *, .focus form > * { min-width: 0; }
.focus label:not(.check), .auth label { margin-bottom: -8px; }
.warning { display: flex; gap: 16px; padding: 24px; border-radius: var(--r-card); background: var(--error-container); color: var(--on-error-container); }
.warning p { margin-top: 8px; }
.steps { display: flex; gap: 8px; max-width: 32rem; color: var(--muted); font-size: .875rem; }
.steps li { flex: 1; padding-top: 8px; border-top: 4px solid var(--outline); }
.steps .done, .steps .now { border-color: var(--primary); }
.steps .done::after { content: " ✓"; }
.steps .now { color: var(--text); font-weight: 600; }
.icon-list { display: grid; gap: 16px; }
.icon-list li, .who { display: flex; gap: 16px; align-items: flex-start; }
.icon-list .icon, .who > .icon { color: var(--primary); }
.who > div { flex: 1; min-width: 0; }
.url { display: block; padding: 12px 16px; border-radius: var(--r-field); background: var(--glass-raised); color: var(--text); word-break: break-all; }
.two, .auth { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 17rem), 1fr)); gap: 16px; }
.auth { grid-template-columns: repeat(auto-fill, minmax(min(100%, 17rem), 1fr)); max-width: 52rem; }
.auth .card { align-content: start; }

/* Focused tasks */
.code { font: 600 1.75rem/1.2 ui-monospace, Menlo, Consolas, monospace; letter-spacing: .15em; text-align: center; }
.choice { display: flex; flex-wrap: wrap; gap: 8px; }
.choice button { flex: 1 1 8rem; }
.after { color: var(--muted); font-size: .9375rem; }
.message { justify-items: center; padding: 40px 24px; text-align: center; }
.message h1 { font-size: 1.75rem; }
.badge { display: grid; place-items: center; width: 64px; height: 64px; border-radius: 50%; background: var(--primary-container); color: var(--on-primary-container); }
.badge .icon { width: 32px; height: 32px; }
.badge.bad { background: var(--error-container); color: var(--on-error-container); }

/* Landing */
.hero { display: grid; gap: 40px; align-items: center; padding: 8px 0 24px; }
.hero h1 { font-size: clamp(2.25rem, 1.5rem + 3vw, 3.5rem); line-height: 1.12; }
.hero .lead { margin-top: 24px; font-size: 1.25rem; }
.hero-scene { position: relative; max-width: 36rem; }
.hero-art { width: 100%; height: auto; }
.hero-art [id] { transform-box: fill-box; transform-origin: center; }
.hero-art #h-time { transform-origin: left; }
.hero-art #h-level { transform-origin: bottom; }
#h-toggle { position: absolute; left: 0; bottom: 0; min-height: 44px; padding: 8px 20px; background: var(--glass); font-size: .9375rem; }
#h-toggle[hidden] { display: none; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 32px; }
.actions .btn { min-height: 56px; padding: 8px 32px; }
.actions .btn:not(.primary, :active) { background: var(--glass); } /* on the backdrop, where the raised tint is too light for its text */
.block { margin-top: 64px; }
.block > h2 { margin-bottom: 24px; font-size: 1.75rem; }
.block > .lead { margin: -16px 0 24px; }
.block > .muted { margin-top: 16px; }
.setup { display: grid; gap: 16px; counter-reset: step; }
.setup li { display: grid; align-content: start; gap: 12px; counter-increment: step; }
.setup li::before { content: counter(step); display: grid; place-items: center; width: 40px; height: 40px; border-radius: 50%; background: var(--primary-container); color: var(--on-primary-container); font-weight: 600; }
.setup h3 { font-size: 1.125rem; }
/* Abilities: no panes, no badges: the icon itself, large, in the brand colour turned a little round the colour wheel per
   item (green to teal to blue), with a soft glow of the same colour beneath it. */
.tiles { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 19rem), 1fr)); gap: 40px 32px; }
.tiles p { margin-top: 4px; color: var(--muted); }
.tiles li { display: grid; grid-template-columns: 56px 1fr; column-gap: 16px; align-content: start; } /* phone: icon beside text */
.tiles .tile-icon { grid-column: 1; grid-row: 1 / span 2; }
.tiles h3, .tiles p { grid-column: 2; }
/* One filter, on the svg itself: a hue-rotate filter on the wrapper around the svg's own drop-shadow made iOS
   Safari draw the icons in the wrong place or not at all. */
.tile-icon { display: block; color: var(--accent); }
.tile-icon .icon { width: 56px; height: 56px; stroke-width: 1.5; filter: drop-shadow(0 6px 14px var(--accent-glow)) saturate(1.5); }
.tiles li:nth-child(1) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(-50deg) saturate(1.5); }
.tiles li:nth-child(2) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(-30deg) saturate(1.5); }
.tiles li:nth-child(3) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(-10deg) saturate(1.5); }
.tiles li:nth-child(4) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(10deg) saturate(1.5); }
.tiles li:nth-child(5) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(30deg) saturate(1.5); }
.tiles li:nth-child(6) .icon { filter: drop-shadow(0 6px 14px var(--accent-glow)) hue-rotate(50deg) saturate(1.5); }
.block:has(.tiles)::before, #risks::before { display: none; } /* no glass here to light */
.names { margin-top: 8px; font-size: 1.25rem; }

/* Pricing */
.intro { max-width: 52rem; margin: 0 auto; text-align: center; }
.intro h1 { margin-bottom: 16px; font-size: 2.5rem; }
.plans { max-width: 52rem; margin: 40px auto 0; gap: 24px; }
.plan { display: flex; flex-direction: column; gap: 16px; padding: 32px 24px; }
.plan .price { font-size: 2rem; line-height: 1.2; }
.plan dl { flex: 1; }
.plan dl div { display: flex; justify-content: space-between; gap: 16px; padding: 12px 0; border-top: 1px solid var(--outline); }
.plan dt { color: var(--muted); }
.plan dd { font-weight: 600; text-align: right; overflow-wrap: normal; }

/* Privacy and terms */
.read h1 { margin-bottom: 8px; font-size: 2.5rem; }
.read section { margin-top: 40px; }
.read h2 { margin-bottom: 12px; }
.read p + p { margin-top: 12px; }
.read ul { display: grid; gap: 12px; padding-left: 20px; list-style: disc; }

/* Account */
.account { display: grid; grid-template-columns: minmax(0, 1fr); gap: 24px; }
.rail { display: flex; justify-content: space-between; padding: 8px; }
.rail a { display: flex; flex: 1 1 auto; flex-direction: column; align-items: center; justify-content: center; gap: 4px; min-height: 56px; border-radius: 16px; color: var(--text); font-size: .8125rem; font-weight: 500; text-decoration: none; }
.rail a:hover { background: var(--glass-raised); }
.rail .icon { color: var(--primary); }
.sections { display: grid; grid-template-columns: minmax(0, 1fr); gap: 32px; }
.sections > [id] > h2 { margin-bottom: 16px; }
.next { display: grid; justify-items: start; gap: 16px; }
.next > * { min-width: 0; max-width: 100%; }
.next .copy, .next .paths { width: 100%; }
.next .label { margin-bottom: -8px; }
.items > li { padding: 16px 0; border-top: 1px solid var(--outline); }
.items > li:first-child { padding-top: 0; border-top: 0; }
.items > li:last-child { padding-bottom: 0; }
.items + .muted, .items + .add { margin-top: 16px; }
.who { flex-wrap: wrap; }
.who > div { flex-basis: 10rem; }
.state { display: inline-flex; align-items: center; gap: 8px; color: var(--muted); font-size: .9375rem; font-weight: 500; }
.state .icon { width: 20px; height: 20px; }
.state.on { color: var(--primary); }
.manage { display: flex; flex-wrap: wrap; align-items: flex-start; justify-content: space-between; gap: 8px; margin-top: 8px; }
.manage details[open] { flex: 1 1 16rem; }
.more { margin-top: 16px; border-top: 1px solid var(--outline); padding-top: 8px; }
.more .paths, .more .copy { margin-bottom: 16px; }
.copy { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }
.copy .url { flex: 1 1 14rem; }
.paths { display: grid; gap: 12px; }
.paths dt { font-weight: 600; }
.plan-line { font-size: 1.125rem; }
progress { display: block; width: 100%; height: 8px; margin: 12px 0; border: 0; border-radius: 4px; overflow: hidden; appearance: none; -webkit-appearance: none; background: var(--glass-raised); }
progress::-webkit-progress-bar { background: transparent; }
progress::-webkit-progress-value { border-radius: 4px; background: var(--primary); }
progress::-moz-progress-bar { border-radius: 4px; background: var(--primary); }
.part { margin-top: 24px; padding-top: 24px; border-top: 1px solid var(--outline); }
.part p + form { margin-top: 16px; }
.subscribe { display: grid; justify-items: start; gap: 16px; }
.subscribe .check { width: 100%; }
.ir-steps { display: grid; gap: 8px; margin-bottom: 16px; padding-left: 20px; list-style: decimal; }
.ir-form { display: grid; gap: 8px; }
.ir-form label { margin: 8px 0 0; }
.ir-form button { justify-self: start; margin-top: 8px; }
.setting { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 16px; }
.setting > div { flex: 1 1 16rem; min-width: 0; }

@media (min-width: 30rem) {
  .bar { gap: 0 16px; }
  .brand { font-size: 1.25rem; }
  .bar nav a.setup-link { display: inline-flex; }
  .bar nav a:not(.btn) { padding: 0 12px; }
  .bar .btn { padding: 8px 20px; }
}
@media (min-width: 56rem) {
  .tiles li { display: block; }
  .tiles .tile-icon { margin-bottom: 16px; }
  main, footer { padding-left: 32px; padding-right: 32px; }
  .bar { width: calc(100% - 64px); max-width: 72rem; }
  main { padding-top: 40px; padding-bottom: 96px; }
  .hero { grid-template-columns: 1.1fr 1fr; gap: 64px; }
  .hero::before { inset: -30% -15% -25% -10%; background: radial-gradient(30% 40% at 74% 50%, var(--glow-1), transparent), radial-gradient(44% 48% at 74% 50%, var(--glow-1), transparent), radial-gradient(30% 30% at 92% 32%, var(--glow-2), transparent), radial-gradient(30% 34% at 12% 20%, var(--glow-3), transparent); }
  .block { margin-top: 96px; }
  .setup { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .account { grid-template-columns: 14rem minmax(0, 48rem); gap: 64px; }
  .rail { position: sticky; top: 24px; align-self: start; flex-direction: column; gap: 4px; }
  .rail a { flex-direction: row; justify-content: start; gap: 12px; min-height: 48px; padding: 0 16px; font-size: .9375rem; }
}
@media (prefers-reduced-motion: no-preference) { html { scroll-behavior: smooth; } }
@media (prefers-reduced-motion: reduce) { * { transition: none !important; } }
`;
