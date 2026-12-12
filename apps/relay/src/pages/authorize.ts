// `/authorize`: OAuth consent for an MCP client (Claude). Sign in if needed, show the client and where the
// tokens go, Approve/Deny. The grant's props are {userId}.
import { AuthorizationError, CimdFetchError, type ConsentDescription } from "@cloudflare/workers-oauth-provider";
import type { AuthProps, Env } from "../env";
import { appIdentity } from "../grants";
import { signupAllowed } from "../passkeys";
import { sameOrigin, sessionUser } from "../sessions";
import { escapeHtml } from "../util";
import { messagePage, page, securityHeaders, signInBlock, steps } from "./layout";

export const GRANTED_SCOPES = ["tv"];

/**
 * Access leaves this computer, so the user must vouch for the request. Verified domains too: anyone can publish a
 * "Claude" on their own domain.
 */
const needsVouching = (d: ConsentDescription): boolean => !d.redirectIsLoopback;

function consentBody(d: ConsentDescription, handle: string, userName: string): string {
  const remote = needsVouching(d);
  const unknown = remote && !d.clientDomain; // self-registered: nothing but the host is known
  const host = escapeHtml(d.redirectHost);
  const name = `<bdi>${escapeHtml(appIdentity(d).name)}</bdi>`;
  // A verified domain proves who publishes the app, not that its name is honest: always show both.
  const title = unknown ? host : d.clientDomain ? `${name} (${escapeHtml(d.clientDomain)})` : name;
  const origin = d.clientDomain
    ? `Published by <strong>${escapeHtml(d.clientDomain)}</strong>.`
    : unknown
      ? `It calls itself "${name}"; that name is not verified.`
      : "This app registered itself; its name is not verified.";
  const warning = remote
    ? `<section class="card warn"><strong>Allow gives ${host} control of your TVs: it can see the screen, press buttons and type.</strong>
Continue only if you just started this connection yourself. If someone sent you here, press Deny.</section>`
    : "";
  const loopback = d.redirectIsLoopback
    ? `<p class="pill warn">This sends access to an app on a computer (${host}). Continue only if you just started connecting from it.</p>`
    : "";
  const vouch = remote
    ? `<label class="check"><input type="checkbox" name="started" value="yes" required><span>I started this connection from <strong>${host}</strong></span></label>`
    : "";
  return `${steps(3)}<h1>Connect ${title}?</h1>
${warning}
<section class="card">
<p><strong>${title}</strong> wants to use the TVs of ${escapeHtml(userName)}'s account: see the screen, press buttons, open apps and type.</p>
<p>${origin} Access goes to <strong>${host}</strong>.</p>
${loopback}
<form method="post" action="/authorize">
<input type="hidden" name="handle" value="${escapeHtml(handle)}">
${vouch}
<div class="row">
<button type="submit" name="decision" value="approve" class="primary">Allow</button>
<button type="submit" name="decision" value="deny" formnovalidate>Deny</button>
</div>
</form>
<p class="muted">Purchases, sign-ins and settings changes need an extra confirmation, but the AI agent gives it, not you. Disconnect any time on this site's account page.</p>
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
    const details = await oauth.describeConsent(approved.request);
    if (needsVouching(details) && form.get("started") !== "yes") {
      return messagePage("Not connected", "Tick the box to confirm you started this connection, then start connecting again.", 400);
    }
    const props: AuthProps = { userId: user.id };
    const { redirectTo } = await oauth.completeAuthorization({
      request: approved.request,
      userId: user.id,
      metadata: appIdentity(details),
      scope: GRANTED_SCOPES,
      props,
      // Keep earlier grants: a client (Gemini, DCR) may re-run authorize and never redeem the new code; revoking
      // would kill the token it still uses (seen 2026-12-08). Unused grants expire; the account page revokes the rest.
      revokeExistingGrants: false,
    });
    const headers = securityHeaders(new Headers(approved.headers));
    headers.set("Location", redirectTo);
    return new Response(null, { status: 302, headers });
  } catch (e) {
    return renderError(e);
  }
}
