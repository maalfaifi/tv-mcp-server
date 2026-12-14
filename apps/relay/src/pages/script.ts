// The pages' script (/app.js, with hero.ts's scene): passkey ceremonies, copy buttons, confirm dialogs. Wired by data-* attributes.
export const SCRIPT = `
"use strict";
(function () {
  let clearing;
  const status = (t) => {
    const el = document.getElementById("status");
    if (!el) return;
    el.textContent = t || "";
    clearTimeout(clearing);
    if (t) clearing = setTimeout(() => status(""), 10000); // it floats over the page
  };
  const enc = (buf) => btoa(String.fromCharCode(...new Uint8Array(buf))).replace(/\\+/g, "-").replace(/\\//g, "_").replace(/=+$/, "");
  const dec = (s) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4)), (c) => c.charCodeAt(0));
  async function post(url, body) {
    const r = await fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body || {}), credentials: "same-origin" });
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw Object.assign(new Error(j.error_description || j.error || "HTTP " + r.status), { code: j.error });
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
  async function signIn() {
    const opts = await post("/auth/login/options");
    const cred = await navigator.credentials.get({ publicKey: request(opts) });
    await post("/auth/login/verify", { response: authJSON(cred) });
  }
  const actions = {
    async login(el) {
      await signIn();
      if (el.dataset.next) location.assign(el.dataset.next); else location.reload();
    },
    async signup() {
      const name = (document.getElementById("signup-name") || {}).value || "";
      if (!name.trim()) throw new Error("Enter your name first.");
      await register("/auth/signup/options", "/auth/signup/verify", { name });
      location.reload();
    },
    async "add-passkey"() {
      try { await register("/auth/passkeys/options", "/auth/passkeys/verify"); }
      catch (err) {
        if (err.code !== "reauth") throw err;
        // Sign-in too old: sign in now; a second passkey prompt in a row may be blocked, so the user presses again.
        await signIn();
        return status("Signed in again. Press Add a passkey once more.");
      }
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
