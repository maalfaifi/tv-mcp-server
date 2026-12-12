// `/pair`: link a TV by the code on its screen, in two POSTs: code → review (which TV, how old) → approve or deny.
// The TV's QR code opens `?code=`. Anyone can send such a link for a TV of their own (reverse pairing), so a code
// from a URL is never enough: only its first half is kept, and the person types the rest from the TV they look at.
import type { Env } from "../env";
import { decidePairing, formatUserCode, lookupPairing, normalizeUserCode, normalizeUserCodeHalf, type Pairing } from "../pairing";
import { signupAllowed } from "../passkeys";
import { sameOrigin, sessionUser } from "../sessions";
import { escapeHtml, now } from "../util";
import { signInBlock, steps, warning } from "./components";
import { icon } from "./icons";
import { securityHeaders } from "./security";
import { messagePage, page } from "./shell";

const TITLE = "Link your TV";
const HEAD = (at: 1 | 2) => `${steps(at)}<h1>${TITLE}</h1>`;
const RATE_LIMITED = "Too many wrong codes. Wait 15 minutes and try again.";

/** Asks for the whole code or, when the URL gave its first half, for the last 4 letters. */
function codePage(first: string | null, error?: string, status = 200): Response {
  const field = first
    ? `<p class="code">${escapeHtml(first)}-····</p>
<input type="hidden" name="first" value="${escapeHtml(first)}">
<label for="last">Last 4 letters on your TV</label>
<input id="last" class="code-input" name="last" maxlength="4" autocomplete="off" autocapitalize="characters" spellcheck="false" placeholder="XXXX" required>`
    : `<label for="code">Code on your TV</label>
<input id="code" class="code-input" name="code" autocomplete="off" autocapitalize="characters" spellcheck="false" placeholder="XXXX-XXXX" required>`;
  const intro = first ? "Your TV shows a code that starts like this. Type its last 4 letters." : "Enter the code shown on your TV.";
  return page(
    TITLE,
    `${HEAD(2)}<p class="lead">${intro}</p>
${error ? warning(escapeHtml(error)) : ""}
<section class="card">
<form method="post" action="/pair">
${field}
<button type="submit" class="primary full">Continue</button>
</form>
</section>
<p class="after">No TV in front of you showing this code? <a href="/">Cancel</a></p>`,
    { status },
  );
}

function startedAgo(createdAt: number): string {
  const min = Math.floor((now() - createdAt) / 60_000);
  return min < 1 ? "less than a minute ago" : `${min} min ago`;
}

function reviewPage(p: Pairing, userName: string): Response {
  return page(
    TITLE,
    `${HEAD(2)}
${warning(`<strong>Link only a TV you are looking at right now.</strong>
<p>If someone sent you this link or code, stop and press Not my TV. A stranger's TV would receive what your AI sends and could mislead it.</p>`)}
<section class="card">
<p class="code">${escapeHtml(formatUserCode(p.user_code))}</p>
<div class="who">${icon("tv")}<div><strong>${escapeHtml(p.model ?? "Unknown model")}</strong><p class="muted">Pairing started ${startedAgo(p.created_at)}</p></div></div>
<form method="post" action="/pair">
<input type="hidden" name="code" value="${escapeHtml(p.user_code)}">
<label for="name">TV name</label>
<input id="name" name="name" value="Living Room" maxlength="40" required>
<div class="choice">
<button type="submit" name="decision" value="approve" class="primary">Link TV</button>
<button type="submit" name="decision" value="deny" formnovalidate>Not my TV</button>
</div>
</form>
</section>
<p class="after">Linking lets the AI apps you add to ${escapeHtml(userName)}'s account control this TV.</p>`,
  );
}

// GET /pair
export async function pairPage(request: Request, env: Env): Promise<Response> {
  const params = new URL(request.url).searchParams;
  if (params.has("code")) {
    // Drops the second half from the address bar too. `first` then survives the reload after sign-in.
    const code = normalizeUserCode(params.get("code"));
    const headers = new Headers({ Location: code ? `/pair?first=${code.slice(0, 4)}` : "/pair" });
    return new Response(null, { status: 303, headers: securityHeaders(headers) });
  }
  const user = await sessionUser(env.DB, request);
  if (!user) {
    return page(TITLE, `${HEAD(1)}${signInBlock(await signupAllowed(env), "Sign in first, then link your TV.")}`);
  }
  return codePage(normalizeUserCodeHalf(params.get("first")));
}

// POST /pair: without a decision it is the code form, with one the review form.
export async function pairAction(request: Request, env: Env): Promise<Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  const form = await request.formData();
  const decision = form.get("decision");
  if (decision !== "approve" && decision !== "deny") {
    const first = normalizeUserCodeHalf(form.get("first"));
    const found = await lookupPairing(env, user.id, first ? `${first}${form.get("last") ?? ""}` : form.get("code"));
    if (found.ok) return reviewPage(found.pairing, user.name);
    return found.reason === "rate_limited"
      ? codePage(first, RATE_LIMITED, 429)
      : codePage(first, "That code is wrong or has expired. Check the TV.", 404);
  }
  const res = await decidePairing(env, user.id, form.get("code"), decision, form.get("name"));
  if (!res.ok) {
    if (res.reason === "bad_name") return messagePage("Not linked", "A TV name has 1 to 40 characters.", 400);
    if (res.reason === "rate_limited") return messagePage("Not linked", RATE_LIMITED, 429);
    return messagePage("Not linked", "That code is wrong or has expired. Start again on the TV.", 404);
  }
  return decision === "approve"
    ? messagePage("TV linked", "Your TV finishes linking in a few seconds. Next: add your MCP URL to your AI.", 200, {
        icon: "check",
        action: { href: "/", label: "Add to your AI" },
      })
    : messagePage("Not linked", "The TV was not linked.");
}
