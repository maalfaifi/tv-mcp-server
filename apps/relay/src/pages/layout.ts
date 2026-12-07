// Page shell, security headers and the shared static assets (script + stylesheet) of the relay's pages.
import { escapeHtml } from "../util";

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

export function page(title: string, body: string, init: { status?: number; headers?: HeadersInit } = {}): Response {
  const headers = securityHeaders(new Headers(init.headers));
  headers.set("Content-Type", "text/html; charset=utf-8");
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)}</title>
<link rel="stylesheet" href="/app.css">
<script src="/app.js" defer></script>
</head>
<body>
<main>
${body}
<p id="status" role="status" aria-live="polite"></p>
</main>
</body>
</html>`;
  return new Response(html, { status: init.status ?? 200, headers });
}

export function messagePage(title: string, message: string, status = 200): Response {
  return page(title, `<h1>${escapeHtml(title)}</h1><p>${escapeHtml(message)}</p><p><a href="/">Your account</a></p>`, { status });
}

/** Passkey sign-in, plus sign-up when allowed. The script reloads the page once signed in. */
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
<button type="button" class="primary" data-action="login">Sign in with a passkey</button>
</section>
${signup}`;
}

export const STYLES = `
:root { color-scheme: light dark; --fg: #1d1d1f; --bg: #f5f5f7; --card: #fff; --muted: #6e6e73; --accent: #0a66c2; --danger: #c62828; --border: #d2d2d7; }
@media (prefers-color-scheme: dark) { :root { --fg: #f5f5f7; --bg: #000; --card: #1c1c1e; --muted: #98989d; --accent: #4da3ff; --danger: #ff6b6b; --border: #38383a; } }
* { box-sizing: border-box; }
body { margin: 0; font: 16px/1.45 -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; color: var(--fg); background: var(--bg); }
main { max-width: 34rem; margin: 0 auto; padding: 1.25rem 1rem 3rem; }
h1 { font-size: 1.6rem; margin: .5rem 0 1rem; }
h2 { font-size: 1.1rem; margin: 0 0 .5rem; }
.card { background: var(--card); border: 1px solid var(--border); border-radius: 14px; padding: 1rem; margin: 0 0 1rem; }
label { display: block; font-size: .9rem; color: var(--muted); margin: .25rem 0; }
input { width: 100%; font: inherit; padding: .65rem .75rem; border: 1px solid var(--border); border-radius: 10px; background: var(--bg); color: var(--fg); margin-bottom: .6rem; }
button { font: inherit; padding: .65rem 1rem; border-radius: 10px; border: 1px solid var(--border); background: var(--card); color: var(--fg); cursor: pointer; min-height: 44px; }
button.primary { background: var(--accent); border-color: var(--accent); color: #fff; width: 100%; }
button.danger { color: var(--danger); }
.row { display: flex; gap: .5rem; flex-wrap: wrap; align-items: center; }
.row > * { flex: 1 1 auto; }
.muted { color: var(--muted); font-size: .9rem; }
.code { font: 600 1.8rem/1.2 ui-monospace, Menlo, monospace; letter-spacing: .12em; text-align: center; margin: .5rem 0 1rem; }
.pill { display: inline-block; font-size: .8rem; padding: .1rem .55rem; border-radius: 999px; border: 1px solid var(--border); }
.on { color: #2e7d32; border-color: #2e7d32; }
.warn { border-color: var(--danger); }
code.url { display: block; word-break: break-all; padding: .5rem; background: var(--bg); border-radius: 8px; margin: .25rem 0 .5rem; }
ul.tvs { list-style: none; padding: 0; margin: 0; }
ul.tvs li { border-top: 1px solid var(--border); padding: .75rem 0; }
ul.tvs li:first-child { border-top: 0; }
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
    async login() {
      const opts = await post("/auth/login/options");
      const cred = await navigator.credentials.get({ publicKey: request(opts) });
      await post("/auth/login/verify", { response: authJSON(cred) });
      location.reload();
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
