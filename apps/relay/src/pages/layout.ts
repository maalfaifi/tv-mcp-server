// Page shell, security headers and the shared static assets (script + stylesheet) of the relay's pages.
import { escapeHtml } from "../util";
import { BRAND } from "./brand";

const NAME = escapeHtml(BRAND.name);

const CSP = [
  "default-src 'none'",
  "script-src 'self'",
  "style-src 'self'",
  "img-src 'self' data:",
  "connect-src 'self'",
  "base-uri 'none'",
  "frame-ancestors 'none'",
].join("; ");

export function securityHeaders(h: Headers): Headers {
  h.set("Content-Security-Policy", CSP);
  h.set("X-Frame-Options", "DENY");
  // same-origin, not no-referrer: with no-referrer, Safari sends `Origin: null` on form POSTs (breaks sameOrigin).
  h.set("Referrer-Policy", "same-origin");
  h.set("X-Content-Type-Options", "nosniff");
  h.set("Strict-Transport-Security", "max-age=31536000");
  h.set("Cache-Control", "no-store");
  return h;
}

export const MARK = `<svg viewBox="0 0 48 48" aria-hidden="true"><rect x="4" y="8" width="40" height="28" rx="8" fill="#FF7A45"/><circle cx="17" cy="22" r="3" fill="#0E0F13"/><circle cx="24" cy="22" r="3" fill="#0E0F13"/><circle cx="31" cy="22" r="3" fill="#0E0F13"/><rect x="18" y="38" width="12" height="3" rx="1.5" fill="#FF7A45"/></svg>`;
const FAVICON = `data:image/svg+xml,${encodeURIComponent(MARK.replace("<svg ", '<svg xmlns="http://www.w3.org/2000/svg" '))}`;

/** 3-step progress: 1 sign in, 2 link TV, 3 add to AI. `at` = current step. */
export function steps(at: 1 | 2 | 3): string {
  const names = ["Sign in", "Link TV", "Add to AI"];
  return `<ol class="steps" aria-label="Progress">${names
    .map((n, i) => `<li class="${i + 1 < at ? "done" : i + 1 === at ? "now" : ""}"${i + 1 === at ? ' aria-current="step"' : ""}>${n}</li>`)
    .join("")}</ol>`;
}

export function page(title: string, body: string, init: { status?: number; headers?: HeadersInit } = {}): Response {
  const headers = securityHeaders(new Headers(init.headers));
  headers.set("Content-Type", "text/html; charset=utf-8");
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)} · ${NAME}</title>
<link rel="icon" href="${FAVICON}">
<link rel="stylesheet" href="/app.css">
<script src="/app.js" defer></script>
</head>
<body>
<main>
<header class="brand"><a href="/" aria-label="${NAME} home">${MARK}<span>${NAME}</span></a>
<nav aria-label="Site"><a href="/#start">Quick start</a><a href="/pricing">Pricing</a><a href="/">Account</a></nav></header>
${body}
<p id="status" role="status" aria-live="polite"></p>
</main>
<footer><a href="/privacy">Privacy</a><a href="/terms">Terms</a><a href="/apk">APK</a></footer>
</body>
</html>`;
  return new Response(html, { status: init.status ?? 200, headers });
}

export function messagePage(title: string, message: string, status = 200, headers?: HeadersInit): Response {
  return page(title, `<h1>${escapeHtml(title)}</h1><p>${escapeHtml(message)}</p><p><a href="/">Back to ${NAME}</a></p>`, { status, headers });
}

/** Once signed in, the script opens `next`, or reloads the page (do not omit `next` on a POST's response). */
export function signInButton(next?: string): string {
  return `<button type="button" class="primary" data-action="login"${next ? ` data-next="${escapeHtml(next)}"` : ""}>Sign in with a passkey</button>`;
}

/** Passkey sign-in, plus sign-up when allowed. */
export function signInBlock(signupOpen: boolean, intro: string): string {
  const signup = signupOpen
    ? `<section class="card">
<h2>New here?</h2>
<label for="signup-name">Your name</label>
<input id="signup-name" autocomplete="name" maxlength="60" placeholder="e.g. Sam">
<button type="button" data-action="signup">Create account with a passkey</button>
</section>`
    : "";
  return `<p>${escapeHtml(intro)}</p>
<section class="card">
${signInButton()}
</section>
${signup}`;
}

export const STYLES = `
:root { color-scheme: light dark; --fg: #0E0F13; --bg: #F4F1EC; --card: #fff; --muted: #5d5f66; --accent: #D9531E; --link: #B4441A;
  --btn: #0E0F13; --btn-fg: #F4F1EC; --danger: #c62828; --ok: #1f7a3a; --border: #e2ddd4; --field: #F4F1EC; }
@media (prefers-color-scheme: dark) { :root { --fg: #F4F1EC; --bg: #0E0F13; --card: #1A1C22; --muted: #a3a5ad; --accent: #FF7A45; --link: #FF7A45;
  --btn: #FF7A45; --btn-fg: #0E0F13; --danger: #ff6b6b; --ok: #4cc26f; --border: #2b2e36; --field: #0E0F13; } }
* { box-sizing: border-box; }
body { margin: 0; font: 16px/1.5 -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", sans-serif; color: var(--fg); background: var(--bg); overflow-wrap: anywhere; }
a { color: var(--link); }
main { max-width: 34rem; margin: 0 auto; padding: 1.25rem 1rem 3rem; }
header.brand { margin: 0 0 1.5rem; display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: .5rem; }
footer { display: flex; gap: 1rem; font-size: .9rem; max-width: 34rem; margin: 0 auto; padding: 0 1rem 2rem; border-top: 1px solid var(--border); padding-top: 1rem; }
footer a { color: var(--muted); }
header nav { display: flex; margin: 0 -.3rem; }
header nav a { display: inline-flex; align-items: center; min-height: 44px; padding: 0 .3rem; font-size: .95rem; font-weight: 500; color: var(--muted); text-decoration: none; border-radius: 8px; }
header nav a:hover, header nav a:focus-visible { color: var(--fg); text-decoration: underline; text-underline-offset: .25em; }
@media (min-width: 30rem) { header nav { gap: .75rem; } }
header.brand > a { display: inline-flex; align-items: center; gap: .5rem; color: var(--fg); text-decoration: none; font-weight: 700; font-size: 1.5rem; letter-spacing: -.03em; }
header.brand svg { width: 32px; height: 32px; }
h1 { font-size: 1.9rem; line-height: 1.15; font-weight: 700; letter-spacing: -.03em; margin: .5rem 0 1rem; }
h2 { font-size: 1.1rem; font-weight: 700; letter-spacing: -.02em; margin: 0 0 .5rem; }
.card { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 1.1rem; margin: 0 0 1rem; }
label { display: block; font-size: .9rem; color: var(--muted); margin: .25rem 0; }
input { width: 100%; font: inherit; padding: .7rem .85rem; border: 1px solid var(--border); border-radius: 12px; background: var(--field); color: var(--fg); margin-bottom: .7rem; }
label.check { display: flex; gap: .6rem; align-items: flex-start; font-size: 1rem; color: var(--fg); margin: 0 0 1rem; }
label.check input { flex: none; width: 1.25rem; height: 1.25rem; margin: .15rem 0 0; accent-color: var(--accent); }
input:focus-visible, button:focus-visible, a:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }
input.code-input { font: 700 1.9rem/1.2 ui-monospace, Menlo, monospace; letter-spacing: .25em; text-align: center; text-transform: uppercase; padding: 1rem .5rem; }
button, .btn { display: inline-flex; align-items: center; justify-content: center; text-decoration: none; font: inherit; font-weight: 600; padding: .7rem 1.2rem; border-radius: 999px; border: 1px solid var(--border); background: var(--card); color: var(--fg); cursor: pointer; min-height: 44px; }
button.primary, a.btn.primary { background: var(--btn); border-color: var(--btn); color: var(--btn-fg); min-height: 52px; }
button.primary { width: 100%; }
@media (max-width: 30rem) { a.btn.primary { width: 100%; } }
button:disabled { opacity: .6; cursor: default; }
button.danger { color: var(--danger); }
.row { display: flex; gap: .5rem; flex-wrap: wrap; align-items: center; }
.row > * { flex: 1 1 auto; }
.muted { color: var(--muted); font-size: .9rem; }
.code { font: 700 1.9rem/1.2 ui-monospace, Menlo, monospace; letter-spacing: .2em; text-align: center; margin: .5rem 0 1rem; }
.pill { display: inline-block; font-size: .85rem; padding: .15rem .65rem; border-radius: 999px; border: 1px solid var(--border); }
.on { color: var(--ok); border-color: var(--ok); }
.warn { color: var(--danger); border-color: var(--danger); }
code.url { display: block; word-break: break-all; padding: .7rem .85rem; background: var(--field); border: 1px solid var(--accent); border-radius: 12px; margin: .25rem 0 .7rem; font-size: .95rem; }
ol.steps { display: flex; gap: .4rem; list-style: none; padding: 0; margin: 0 0 1.25rem; font-size: .8rem; color: var(--muted); }
ol.steps li { flex: 1; padding-top: .45rem; border-top: 4px solid var(--border); }
ol.steps li.done { border-color: var(--accent); }
ol.steps li.now { border-color: var(--accent); color: var(--fg); font-weight: 700; }
ol.ai { list-style: none; padding: 0; margin: 0 0 1rem; display: grid; gap: .6rem; }
ol.ai li { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: .8rem 1rem; }
ol.ai strong { display: block; }
.try { font-weight: 700; color: var(--accent); }
ul.list { list-style: none; padding: 0; margin: 0; }
ul.list li { border-top: 1px solid var(--border); padding: .75rem 0; }
ul.list li:first-child { border-top: 0; }
ol.quick { padding-left: 1.2rem; margin: 0; } ol.quick li { margin: 0 0 .8rem; }
table.plans { width: 100%; border-collapse: separate; border-spacing: 0; margin: 0 0 1rem; background: var(--card); border: 1px solid var(--border); border-radius: 14px; }
table.plans th, table.plans td { text-align: left; padding: .6rem .8rem; border-top: 1px solid var(--border); }
table.plans thead th { border-top: 0; }
table.plans caption { caption-side: bottom; text-align: left; padding-top: .4rem; }
@media (prefers-reduced-motion: reduce) { * { transition: none !important; animation: none !important; } }
#status { color: var(--muted); min-height: 1.5em; }
form.inline { display: inline; }
`;

export const SCRIPT = `
"use strict";
(function () {
  const status = (t) => { const el = document.getElementById("status"); if (el) el.textContent = t || ""; };
  const enc = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\\+/g, "-").replace(/\\//g, "_").replace(/=+$/, "");
  const dec = (s) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4)), (c) => c.charCodeAt(0));
  async function post(url, body) {
    const r = await fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body || {}), credentials: "same-origin" });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(j.error_description || j.error || "HTTP " + r.status);
    return j;
  }
  const creation = (o) => ({ ...o, challenge: dec(o.challenge), user: { ...o.user, id: dec(o.user.id) },
    excludeCredentials: (o.excludeCredentials || []).map((c) => ({ ...c, id: dec(c.id) })) });
  const request = (o) => ({ ...o, challenge: dec(o.challenge), allowCredentials: (o.allowCredentials || []).map((c) => ({ ...c, id: dec(c.id) })) });
  function regJSON(c) {
    if (typeof c.toJSON === "function") return c.toJSON();
    const r = c.response;
    return { id: c.id, rawId: enc(c.rawId), type: c.type, authenticatorAttachment: c.authenticatorAttachment || undefined,
      clientExtensionResults: c.getClientExtensionResults(),
      response: { clientDataJSON: enc(r.clientDataJSON), attestationObject: enc(r.attestationObject),
        transports: r.getTransports ? r.getTransports() : [] } };
  }
  function authJSON(c) {
    if (typeof c.toJSON === "function") return c.toJSON();
    const r = c.response;
    return { id: c.id, rawId: enc(c.rawId), type: c.type, authenticatorAttachment: c.authenticatorAttachment || undefined,
      clientExtensionResults: c.getClientExtensionResults(),
      response: { clientDataJSON: enc(r.clientDataJSON), authenticatorData: enc(r.authenticatorData), signature: enc(r.signature),
        userHandle: r.userHandle ? enc(r.userHandle) : undefined } };
  }
  async function register(optionsUrl, verifyUrl, body) {
    const opts = await post(optionsUrl, body);
    const cred = await navigator.credentials.create({ publicKey: creation(opts) });
    await post(verifyUrl, { response: regJSON(cred) });
  }
  const actions = {
    async login(el) {
      const opts = await post("/auth/login/options");
      const cred = await navigator.credentials.get({ publicKey: request(opts) });
      await post("/auth/login/verify", { response: authJSON(cred) });
      if (el.dataset.next) location.assign(el.dataset.next); else location.reload();
    },
    async signup() {
      const name = (document.getElementById("signup-name") || {}).value || "";
      if (!name.trim()) throw new Error("Enter your name first.");
      await register("/auth/signup/options", "/auth/signup/verify", { name });
      location.reload();
    },
    async "add-passkey"() {
      await register("/auth/passkeys/options", "/auth/passkeys/verify");
      status("Passkey added.");
    },
    async copy(el) {
      await navigator.clipboard.writeText(el.dataset.copy || "");
      status("Copied.");
    },
  };
  document.addEventListener("click", async (e) => {
    const el = e.target.closest("[data-action]");
    if (!el || !actions[el.dataset.action]) return;
    e.preventDefault();
    el.disabled = true;
    status("");
    try { await actions[el.dataset.action](el); }
    catch (err) { status(err && err.name === "NotAllowedError" ? "Cancelled." : (err && err.message) || String(err)); }
    finally { el.disabled = false; }
  });
  document.addEventListener("submit", (e) => {
    const msg = e.target.dataset && e.target.dataset.confirm;
    if (msg && !confirm(msg)) e.preventDefault();
  });
})();
`;

export function asset(kind: "js" | "css"): Response {
  const headers = securityHeaders(new Headers());
  headers.set("Content-Type", kind === "js" ? "text/javascript; charset=utf-8" : "text/css; charset=utf-8");
  headers.set("Cache-Control", "public, max-age=300");
  return new Response(kind === "js" ? SCRIPT : STYLES, { headers });
}
