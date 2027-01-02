// The details card: the page an AI app shows in a sandboxed frame for a `show_details` result (MCP Apps, spec version
// 2026-01-26). One self-contained document: styles and script inline, only posters come from outside. The frame gets its
// data and theme from the app by postMessage. What it shows is untrusted text: only ever set as textContent.
import type { Kind } from "../details-tool";
import { HOSTED_TOKENS_CSS } from "../generated/tokens";
import { BRAND } from "./brand";
import { icon, ICON_CSS, type IconName } from "./icons";

/** What stands in for a missing poster. */
const KIND_ICONS: Record<Kind, IconName> = { movie: "film", series: "tv", music: "music", video: "play", live: "live", other: "info" };

const PLACEHOLDERS = Object.entries(KIND_ICONS)
  .map(([kind, name]) => `<span data-icon="${kind}" hidden>${icon(name)}</span>`)
  .join("");

const STYLES = `${HOSTED_TOKENS_CSS}
*, ::before, ::after { box-sizing: border-box; }
[hidden] { display: none !important; }
html { -webkit-text-size-adjust: 100%; text-size-adjust: 100%; }
body { margin: 0; font: 1rem/1.5 system-ui, -apple-system, "Segoe UI", sans-serif; color: var(--text); background: transparent; overflow-wrap: anywhere; }
h1, p, ul { margin: 0; }
ul { padding: 0; list-style: none; }
${ICON_CSS}
.muted { color: var(--muted); }

.card { display: grid; gap: 16px; padding: 16px; font-size: .9375rem; background: var(--surface); border: 1px solid var(--outline); border-radius: var(--r-card); }
.top { display: flex; gap: 16px; align-items: flex-start; }
.about { flex: 1; min-width: 0; display: grid; gap: 4px; }
h1 { font-size: 1.25rem; line-height: 1.3; font-weight: 600; letter-spacing: -.01em; }
.line { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 12px; margin-top: 4px; }
.rating strong { font-weight: 600; }
.rating::before { content: "\\2605"; content: "\\2605" / ""; margin-inline-end: 4px; color: var(--primary); }
.chip { padding: 2px 10px; border-radius: 999px; font-size: .8125rem; color: var(--on-primary-container); background: var(--primary-container); }

.poster { position: relative; flex: none; width: 96px; aspect-ratio: 2 / 3; display: grid; place-items: center; overflow: hidden; border-radius: var(--r-field); color: var(--primary); background: var(--glass-raised); }
.poster .icon { width: 32px; height: 32px; }
.poster img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
[data-kind="music"] .poster, [data-kind="other"] .poster { aspect-ratio: 1; }
[data-kind="video"] .poster, [data-kind="live"] .poster { width: 128px; aspect-ratio: 16 / 9; }

.rows { display: grid; gap: 8px 16px; padding-top: 16px; border-top: 1px solid var(--outline); }
.rows li { display: grid; align-content: start; }
.rows .muted { font-size: .875rem; }
.name { font-weight: 600; }
@media (min-width: 420px) {
  .rows { grid-template-columns: 1fr 1fr; }
  .poster { width: 128px; }
  [data-kind="video"] .poster, [data-kind="live"] .poster { width: 192px; }
}`;

const SCRIPT = `
"use strict";
(function () {
  const root = document.documentElement;
  const card = document.getElementById("card");
  const part = (name) => card.querySelector('[data-part="' + name + '"]');

  /** Writes a text, or hides its place. */
  function write(name, text) {
    const el = part(name);
    el.textContent = text || "";
    el.hidden = !text;
  }

  /** One row per item, one line per field of \`lines\` (field: its class). */
  function list(name, items, lines) {
    const el = part(name);
    el.hidden = !items;
    el.replaceChildren(...(items || []).map((item) => {
      const row = document.createElement("li");
      for (const field of Object.keys(lines)) {
        if (!item[field]) continue;
        const line = document.createElement("span");
        line.className = lines[field];
        line.dir = "auto";
        line.textContent = item[field];
        row.append(line);
      }
      return row;
    }));
  }

  /** The placeholder stays until the picture has loaded, and for good if it cannot. */
  function poster(kind, url) {
    for (const el of card.querySelectorAll("[data-icon]")) el.hidden = el.dataset.icon !== kind;
    const img = part("image");
    img.hidden = true;
    img.onload = () => { img.hidden = false; };
    if (url) img.src = url; else img.removeAttribute("src");
  }

  function show(details) {
    // An error result has no title: nothing to draw, the AI reads the error.
    if (!details || !details.title) return;
    const rating = details.rating;
    card.dataset.kind = details.kind;
    write("title", details.title);
    write("subtitle", details.subtitle);
    write("year", details.year);
    part("rating").hidden = !rating;
    write("score", rating && rating.value);
    write("source", rating && rating.source);
    write("app", details.app);
    part("line").hidden = !(details.year || rating || details.app);
    write("summary", details.summary);
    list("cast", details.cast, { name: "name", role: "muted" });
    list("facts", details.facts, { label: "muted", value: "" });
    poster(details.kind, details.image_url);
    card.hidden = false;
    // The title's language decides which side the poster is on.
    card.dir = getComputedStyle(part("title")).direction;
  }

  const setTheme = (theme) => { if (theme) root.dataset.theme = theme; };
  setTheme(matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");

  const INITIALIZE = 1;
  const send = (message) => window.parent.postMessage({ jsonrpc: "2.0", ...message }, "*");
  const reportSize = () => send({ method: "ui/notifications/size-changed",
    params: { width: root.clientWidth, height: Math.ceil(root.getBoundingClientRect().height) } });

  const notifications = {
    "ui/notifications/tool-result": (params) => show(params.structuredContent),
    "ui/notifications/host-context-changed": (params) => setTheme(params.theme),
  };
  window.addEventListener("message", (event) => {
    const message = event.data;
    if (event.source !== window.parent || !message || message.jsonrpc !== "2.0") return;
    if (message.method && message.id !== undefined) {
      // The app asks whether the card is alive, or is about to remove it: nothing to save.
      const known = message.method === "ping" || message.method === "ui/resource-teardown";
      send(known ? { id: message.id, result: {} } : { id: message.id, error: { code: -32601, message: "Method not found" } });
    } else if (message.method) {
      const handle = Object.hasOwn(notifications, message.method) && notifications[message.method];
      if (handle) handle(message.params || {});
    } else if (message.id === INITIALIZE && message.result) {
      setTheme((message.result.hostContext || {}).theme);
      send({ method: "ui/notifications/initialized", params: {} });
      new ResizeObserver(reportSize).observe(root);
    }
  });
  send({ id: INITIALIZE, method: "ui/initialize",
    params: { protocolVersion: "2026-01-26", appInfo: { name: "${BRAND.name} details", version: "1.0.0" }, appCapabilities: {} } });
})();
`;

export const DETAILS_CARD = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>${BRAND.name} details</title>
<style>${STYLES}</style>
</head>
<body>
<main id="card" class="card" hidden>
<div class="top">
<div class="poster">${PLACEHOLDERS}<img data-part="image" alt="" hidden></div>
<div class="about">
<h1 data-part="title" dir="auto"></h1>
<p data-part="subtitle" class="muted" dir="auto"></p>
<div data-part="line" class="line">
<span data-part="year" dir="auto"></span>
<span data-part="rating" class="rating"><strong data-part="score" dir="auto"></strong> <span data-part="source" class="muted" dir="auto"></span></span>
<span data-part="app" class="chip" dir="auto"></span>
</div>
</div>
</div>
<p data-part="summary" dir="auto"></p>
<ul data-part="cast" class="rows" aria-label="Cast"></ul>
<ul data-part="facts" class="rows" aria-label="Facts"></ul>
</main>
<script>${SCRIPT}</script>
</body>
</html>
`;
