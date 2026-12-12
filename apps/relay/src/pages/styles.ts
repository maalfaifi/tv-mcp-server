// The pages' only stylesheet (/app.css). Colours, shape and spacing come from the variables; spacing steps are 8px.
// The TV app uses the same colours (apps/androidtv-mcp-server). Mobile first; `wide` pages gain columns.
export const STYLES = `
:root {
  color-scheme: light dark;
  --bg: #F5FAF8; --surface: #FFFFFF; --surface-2: #E9F1EE;
  --text: #171D1B; --muted: #4A5552; --outline: #CBD5D1;
  --primary: #006A60; --on-primary: #FFFFFF;
  --primary-container: #B9F0E6; --on-primary-container: #00201C;
  --error: #BA1A1A; --error-container: #FFDAD6; --on-error-container: #410002;
  --r-card: 24px; --r-field: 12px;
}
@media (prefers-color-scheme: dark) {
  :root {
    --bg: #0E1513; --surface: #17201D; --surface-2: #212B28;
    --text: #DEE4E1; --muted: #B1BCB8; --outline: #3F4946;
    --primary: #82D5C8; --on-primary: #003731;
    --primary-container: #005048; --on-primary-container: #B9F0E6;
    --error: #FFB4AB; --error-container: #93000A; --on-error-container: #FFDAD6;
  }
}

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

/* Buttons and fields */
button, .btn { display: inline-flex; align-items: center; justify-content: center; gap: 8px; min-height: 48px; padding: 8px 24px; border: 1px solid var(--outline); border-radius: 999px; background: transparent; color: var(--primary); font: inherit; font-weight: 600; line-height: 1.25; text-align: center; text-decoration: none; overflow-wrap: normal; cursor: pointer; transition: background-color .15s, box-shadow .15s; }
button:hover, .btn:hover { background: color-mix(in srgb, var(--primary) 8%, transparent); }
button:active, .btn:active { background: color-mix(in srgb, var(--primary) 16%, transparent); }
.primary { border-color: transparent; background: var(--primary); color: var(--on-primary); }
.primary:hover { background: color-mix(in srgb, var(--primary) 90%, var(--text)); }
.primary:active { background: color-mix(in srgb, var(--primary) 80%, var(--text)); }
.tonal { border-color: transparent; background: var(--primary-container); color: var(--on-primary-container); }
.tonal:hover { background: color-mix(in srgb, var(--primary-container) 90%, var(--primary)); }
.tonal:active { background: color-mix(in srgb, var(--primary-container) 80%, var(--primary)); }
.danger { color: var(--error); }
.danger:hover { background: color-mix(in srgb, var(--error) 8%, transparent); }
.danger:active { background: color-mix(in srgb, var(--error) 16%, transparent); }
.full { width: 100%; }
button:disabled { opacity: .6; cursor: default; }
label, .label { display: block; margin-bottom: 8px; font-size: .9375rem; font-weight: 500; }
input, select { width: 100%; min-height: 48px; padding: 8px 16px; border: 1px solid var(--muted); border-radius: var(--r-field); background: var(--surface); color: var(--text); font: inherit; }
input::placeholder { color: var(--muted); opacity: 1; }
input:focus-visible { outline-offset: -1px; }
input.code-input { min-height: 72px; font: 600 1.75rem/1.2 ui-monospace, Menlo, Consolas, monospace; letter-spacing: .15em; text-align: center; text-transform: uppercase; }
.check { display: flex; gap: 16px; align-items: flex-start; margin: 0; padding: 16px; border-radius: var(--r-field); background: var(--surface-2); font-size: 1rem; cursor: pointer; }
.check input { flex: none; width: 24px; min-height: 24px; margin: 0; accent-color: var(--primary); }
.field-row { display: flex; flex-wrap: wrap; gap: 8px; }
.field-row input:not([type="hidden"]) { flex: 1 1 12rem; width: auto; min-width: 0; }
summary { display: flex; align-items: center; min-height: 48px; color: var(--primary); font-weight: 600; cursor: pointer; }
summary::-webkit-details-marker { display: none; }
summary::after { content: ""; width: 8px; height: 8px; margin: -4px 8px 0 12px; border: solid currentColor; border-width: 0 2px 2px 0; transform: rotate(45deg); }
details[open] > summary::after { margin-top: 4px; transform: rotate(225deg); }

/* Shell */
.bar, main, footer { width: 100%; margin: 0 auto; padding-left: 16px; padding-right: 16px; }
.bar, footer { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 0 8px; max-width: 76rem; padding-top: 8px; padding-bottom: 8px; }
.brand { display: inline-flex; align-items: center; gap: 8px; min-height: 48px; color: var(--text); font-size: 1.125rem; font-weight: 600; letter-spacing: -.01em; text-decoration: none; white-space: nowrap; }
.brand svg { width: 32px; height: 32px; }
.bar nav, footer nav { display: flex; align-items: center; gap: 4px; white-space: nowrap; }
.bar nav a:not(.btn), footer a { display: inline-flex; align-items: center; min-height: 48px; padding: 0 8px; border-radius: 999px; color: var(--muted); font-size: .9375rem; font-weight: 500; text-decoration: none; }
.bar nav a:not(.btn):hover, footer a:hover, .bar [aria-current]:not(.btn) { color: var(--text); }
.bar nav a:not(.btn):hover, footer a:hover { background: var(--surface-2); }
.bar .btn { min-height: 44px; padding: 8px 16px; font-size: .9375rem; }
.bar nav a.setup-link { display: none; }
main { flex: 1; padding-top: 24px; padding-bottom: 64px; }
.focus { display: grid; align-content: start; gap: 24px; max-width: 32rem; }
.read { max-width: 46rem; }
.wide { max-width: 76rem; }
footer { color: var(--muted); font-size: .9375rem; }
#status { position: fixed; z-index: 1; left: 50%; bottom: 24px; width: max-content; max-width: calc(100vw - 32px); transform: translateX(-50%); border-radius: var(--r-field); background: var(--text); color: var(--bg); }
#status:not(:empty) { padding: 12px 24px; }

/* Shared pieces */
.card { padding: 24px; border: 1px solid var(--outline); border-radius: var(--r-card); background: var(--surface); }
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
.url { display: block; padding: 12px 16px; border-radius: var(--r-field); background: var(--surface-2); color: var(--text); word-break: break-all; }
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
.hero-art { width: 100%; max-width: 36rem; height: auto; }
.actions { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 32px; }
.actions .btn { min-height: 56px; padding: 8px 32px; }
.block { margin-top: 64px; }
.block > h2 { margin-bottom: 24px; font-size: 1.75rem; }
.block > .lead { margin: -16px 0 24px; }
.block > .muted { margin-top: 16px; }
.setup { display: grid; gap: 16px; counter-reset: step; }
.setup li { display: grid; align-content: start; gap: 12px; counter-increment: step; }
.setup li::before { content: counter(step); display: grid; place-items: center; width: 40px; height: 40px; border-radius: 50%; background: var(--primary-container); color: var(--on-primary-container); font-weight: 600; }
.setup h3 { font-size: 1.125rem; }
.tiles { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 20rem), 1fr)); gap: 16px; }
.tiles li { padding: 24px; border-radius: var(--r-card); background: var(--surface-2); }
.tiles .icon { margin-bottom: 16px; color: var(--primary); }
.tiles p { margin-top: 4px; color: var(--muted); }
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
.rail { display: flex; gap: 8px; margin: 0 -16px; padding: 4px 16px; overflow-x: auto; }
.rail a { display: flex; flex: none; align-items: center; gap: 12px; min-height: 48px; padding: 0 16px; border: 1px solid var(--outline); border-radius: 999px; color: var(--text); font-size: .9375rem; font-weight: 500; text-decoration: none; }
.rail a:hover { background: var(--surface-2); }
.rail .icon { display: none; }
.sections { display: grid; grid-template-columns: minmax(0, 1fr); gap: 32px; }
.sections > section > h2 { margin-bottom: 16px; }
.next { display: grid; justify-items: start; gap: 16px; border-color: transparent; background: var(--primary-container); color: var(--on-primary-container); }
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
progress { display: block; width: 100%; height: 8px; margin: 12px 0; border: 0; border-radius: 4px; overflow: hidden; appearance: none; -webkit-appearance: none; background: var(--surface-2); }
progress::-webkit-progress-bar { background: var(--surface-2); }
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
  .bar, main, footer { padding-left: 32px; padding-right: 32px; }
  main { padding-top: 40px; padding-bottom: 96px; }
  .hero { grid-template-columns: 1.1fr 1fr; gap: 64px; }
  .block { margin-top: 96px; }
  .setup { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .account { grid-template-columns: 14rem minmax(0, 48rem); gap: 64px; }
  .rail { position: sticky; top: 24px; align-self: start; flex-direction: column; gap: 4px; margin: 0; padding: 0; overflow: visible; }
  .rail a { border-color: transparent; }
  .rail .icon { display: block; }
}
@media (prefers-reduced-motion: no-preference) { html { scroll-behavior: smooth; } }
@media (prefers-reduced-motion: reduce) { * { transition: none !important; } }
`;
