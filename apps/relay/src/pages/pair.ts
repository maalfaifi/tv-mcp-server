// `/pair`: approve or deny a TV's pairing code (opened from the TV's QR code, `?code=` prefilled).
import type { Env } from "../env";
import { decidePairing, formatUserCode, lookupPairing, normalizeUserCode } from "../pairing";
import { signupAllowed } from "../passkeys";
import { sameOrigin, sessionUser } from "../sessions";
import { escapeHtml } from "../util";
import { messagePage, page, signInBlock, steps } from "./layout";

const TITLE = "Link your TV";
const HEAD = (at: 1 | 2) => `${steps(at)}<h1>${TITLE}</h1>`;

function codeForm(code: string, error?: string): string {
  return `<section class="card">
${error ? `<p class="pill warn">${escapeHtml(error)}</p>` : ""}
<form method="get" action="/pair">
<label for="code">Code on your TV</label>
<input id="code" class="code-input" name="code" value="${escapeHtml(code)}" autocomplete="off" autocapitalize="characters" spellcheck="false" placeholder="XXXX-XXXX" required>
<button type="submit" class="primary">Continue</button>
</form>
</section>`;
}

const INTRO = "Enter the code shown on your TV. Scanned the QR? It's already filled in.";
const RATE_LIMITED = "Too many wrong codes. Wait 15 minutes and try again.";

// GET /pair
export async function pairPage(request: Request, env: Env): Promise<Response> {
  const rawCode = new URL(request.url).searchParams.get("code") ?? "";
  const user = await sessionUser(env.DB, request);
  if (!user) {
    return page(TITLE, `${HEAD(1)}${signInBlock(await signupAllowed(env), "Sign in first, then link your TV.")}`);
  }
  if (!rawCode) return page(TITLE, `${HEAD(2)}<p>${INTRO}</p>${codeForm("")}`);
  const found = await lookupPairing(env, user.id, rawCode);
  if (!found.ok) {
    const error = found.reason === "rate_limited" ? RATE_LIMITED : "That code is wrong or has expired. Check the TV.";
    return page(TITLE, `${HEAD(2)}<p>${INTRO}</p>${codeForm(rawCode, error)}`, { status: found.reason === "rate_limited" ? 429 : 404 });
  }
  const p = found.pairing;
  const code = normalizeUserCode(rawCode)!;
  return page(
    TITLE,
    `${HEAD(2)}
<section class="card">
<p>Check your TV shows this code:</p>
<p class="code">${escapeHtml(formatUserCode(code))}</p>
<p class="muted">${escapeHtml(p.model ?? "Unknown model")}</p>
<form method="post" action="/pair">
<input type="hidden" name="code" value="${escapeHtml(code)}">
<label for="name">TV name</label>
<input id="name" name="name" value="Living Room" maxlength="40" required>
<div class="row">
<button type="submit" name="decision" value="approve" class="primary">Link TV</button>
<button type="submit" name="decision" value="deny" formnovalidate>Not my TV</button>
</div>
</form>
<p class="muted">Linking lets the AI apps you add to ${escapeHtml(user.name)}'s account control this TV.</p>
</section>`,
  );
}

// POST /pair
export async function pairAction(request: Request, env: Env): Promise<Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  const form = await request.formData();
  const decision = form.get("decision") === "approve" ? "approve" : "deny";
  const res = await decidePairing(env, user.id, form.get("code"), decision, form.get("name"));
  if (!res.ok) {
    if (res.reason === "bad_name") return messagePage("Not linked", "A TV name has 1 to 40 characters.", 400);
    if (res.reason === "rate_limited") return messagePage("Not linked", RATE_LIMITED, 429);
    return messagePage("Not linked", "That code is wrong or has expired. Start again on the TV.", 404);
  }
  return decision === "approve"
    ? messagePage("TV linked", "Your TV finishes linking in a few seconds. Next: add your MCP URL to your AI.")
    : messagePage("Not linked", "The TV was not linked.");
}
