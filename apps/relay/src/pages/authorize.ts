// `/authorize`: OAuth consent for an MCP client (Claude). Sign in if needed, show the client and where the
// tokens go, Approve/Deny. The grant's props are {userId}.
import { AuthorizationError, CimdFetchError, type ConsentDescription } from "@cloudflare/workers-oauth-provider";
import type { AuthProps, Env } from "../env";
import { signupAllowed } from "../passkeys";
import { sameOrigin, sessionUser } from "../sessions";
import { escapeHtml } from "../util";
import { messagePage, page, securityHeaders, signInBlock, steps } from "./layout";

export const GRANTED_SCOPES = ["tv"];

function consentBody(d: ConsentDescription, handle: string, userName: string): string {
  const origin = d.clientDomain
    ? `Published by <strong>${escapeHtml(d.clientDomain)}</strong>.`
    : "This app registered itself; its name is not verified.";
  const loopback = d.redirectIsLoopback
    ? `<p class="pill warn">This sends access to an app on a computer (${escapeHtml(d.redirectHost)}). Continue only if you just started connecting from it.</p>`
    : "";
  return `${steps(3)}<h1>Connect ${escapeHtml(d.clientName)}?</h1>
<section class="card">
<p><strong>${escapeHtml(d.clientName)}</strong> wants to use the TVs of ${escapeHtml(userName)}'s account: see the screen, press buttons, open apps and type.</p>
<p class="muted">${origin} Access goes to <strong>${escapeHtml(d.redirectHost)}</strong>.</p>
${loopback}
<form method="post" action="/authorize">
<input type="hidden" name="handle" value="${escapeHtml(handle)}">
<div class="row">
<button type="submit" name="decision" value="approve" class="primary">Allow</button>
<button type="submit" name="decision" value="deny">Deny</button>
</div>
</form>
<p class="muted">Purchases, sign-ins and settings changes need an extra confirmation, but the AI agent gives it, not you. Disconnect any time in the app.</p>
</section>`;
}

function renderError(error: unknown): Response {
  if (error instanceof AuthorizationError && error.redirectTo) {
    return new Response(null, { status: 302, headers: securityHeaders(new Headers({ Location: error.redirectTo })) });
  }
  if (error instanceof AuthorizationError) return messagePage("Cannot connect", error.description ?? "This sign-in request is not valid. Start again.", 400);
  if (error instanceof CimdFetchError) return messagePage("Cannot connect", "This app could not be verified.", 400);
  throw error;
}

// GET /authorize
export async function authorizePage(request: Request, env: Env): Promise<Response> {
  try {
    const oauth = env.OAUTH_PROVIDER;
    const authRequest = await oauth.parseAuthRequest(request);
    const user = await sessionUser(env.DB, request);
    if (!user) {
      return page("Connect your AI", `${steps(1)}<h1>Connect to your TVs</h1>${signInBlock(await signupAllowed(env), "Sign in to let this app use your TVs.")}`);
    }
    const details = await oauth.describeConsent(authRequest);
    const consent = await oauth.beginConsent(authRequest);
    const headers = new Headers(consent.headers);
    return page("Connect your AI", consentBody(details, consent.handle, user.name), { headers });
  } catch (e) {
    return renderError(e);
  }
}

// POST /authorize
export async function authorizeAction(request: Request, env: Env): Promise<Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again, then start connecting again.", 401);
  const form = await request.formData();
  const handle = String(form.get("handle") ?? "");
  const oauth = env.OAUTH_PROVIDER;
  try {
    if (form.get("decision") !== "approve") {
      const denied = await oauth.denyConsent(request, handle);
      return new Response(null, { status: 302, headers: securityHeaders(new Headers(denied.headers)) });
    }
    const approved = await oauth.approveConsent(request, handle, { scope: GRANTED_SCOPES });
    const props: AuthProps = { userId: user.id };
    const { redirectTo } = await oauth.completeAuthorization({
      request: approved.request,
      userId: user.id,
      metadata: { label: user.name },
      scope: GRANTED_SCOPES,
      props,
      // Keep earlier grants: a client (Gemini, DCR) may re-run authorize and never redeem the new code; revoking
      // would kill the token it still uses (seen 2026-12-08). Tokens expire on their own.
      revokeExistingGrants: false,
    });
    const headers = securityHeaders(new Headers(approved.headers));
    headers.set("Location", redirectTo);
    return new Response(null, { status: 302, headers });
  } catch (e) {
    return renderError(e);
  }
}
