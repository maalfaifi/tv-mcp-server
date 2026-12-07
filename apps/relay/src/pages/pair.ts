// `/pair`: approve or deny a TV's pairing code (opened from the TV's QR code, `?code=` prefilled).
import type { Env } from "../env";
import { decidePairing, formatUserCode, lookupPairing, normalizeUserCode } from "../pairing";
import { signupAllowed } from "../passkeys";
import { sameOrigin, sessionUser } from "../sessions";
import { escapeHtml } from "../util";
import { messagePage, page, signInBlock } from "./layout";

function codeForm(code: string, error?: string): string {
  return `<section class="card">
${error ? `<p class="pill warn">${escapeHtml(error)}</p>` : ""}
<form method="get" action="/pair">
<label for="code">Code shown on the TV</label>
<input id="code" name="code" value="${escapeHtml(code)}" autocomplete="off" autocapitalize="characters" placeholder="XXXX-XXXX" required>
<button type="submit" class="primary">Continue</button>
</form>
</section>`;
}

const RATE_LIMITED = "Too many wrong codes. Wait 15 minutes and try again.";

// GET /pair
export async function pairPage(request: Request, env: Env): Promise<Response> {
  const rawCode = new URL(request.url).searchParams.get("code") ?? "";
  const user = await sessionUser(env.DB, request);
  if (!user) {
    return page("Pair a TV", `<h1>Pair a TV</h1>${signInBlock(await signupAllowed(env), "Sign in to pair this TV with your account.")}`);
  }
  if (!rawCode) return page("Pair a TV", `<h1>Pair a TV</h1>${codeForm("")}`);
  const found = await lookupPairing(env, user.id, rawCode);
  if (!found.ok) {
    const error = found.reason === "rate_limited" ? RATE_LIMITED : "That code is wrong or has expired. Check the TV.";
    return page("Pair a TV", `<h1>Pair a TV</h1>${codeForm(rawCode, error)}`, { status: found.reason === "rate_limited" ? 429 : 404 });
  }
  const p = found.pairing;
  const code = normalizeUserCode(rawCode)!;
  return page(
    "Pair a TV",
    `<h1>Pair a TV</h1>
<section class="card">
<p>Check that the TV shows this code:</p>
<p class="code">${escapeHtml(formatUserCode(code))}</p>
<p class="muted">${escapeHtml(p.model ?? "Unknown model")}${p.contract ? ` · contract ${escapeHtml(p.contract)}` : ""}</p>
<form method="post" action="/pair">
<input type="hidden" name="code" value="${escapeHtml(code)}">
<label for="name">Name this TV</label>
<input id="name" name="name" value="Living Room" maxlength="40" required>
<div class="row">
<button type="submit" name="decision" value="approve" class="primary">Approve</button>
<button type="submit" name="decision" value="deny" formnovalidate>Deny</button>
</div>
</form>
<p class="muted">Approving lets Claude, once you connect it to ${escapeHtml(user.name)}'s account, control this TV.</p>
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
    if (res.reason === "bad_name") return messagePage("Not paired", "A TV name has 1 to 40 characters.", 400);
    if (res.reason === "rate_limited") return messagePage("Not paired", RATE_LIMITED, 429);
    return messagePage("Not paired", "That code is wrong or has expired. Start again on the TV.", 404);
  }
  return decision === "approve"
    ? messagePage("TV approved", "The TV finishes pairing in a few seconds and then shows it is paired.")
    : messagePage("TV denied", "The TV was not paired.");
}
