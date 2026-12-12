// `/`: the account page (sign in/up, TVs, connected apps, plan, passkeys, connector URL, sign out, delete) and its actions.
import { cleanTvName, deleteUser, listUserTvs, renameTv, userOwnsTv, type User } from "../db";
import type { Env } from "../env";
import { connectedApps, revokeGrants, type ConnectedApp } from "../grants";
import { unpairTv } from "../pairing";
import { signupAllowed } from "../passkeys";
import { callsToday, FREE_CALLS_PER_DAY, isPro, redeem, resetsIn } from "../plans";
import { clearedSessionCookie, destroyAllSessions, destroySession, sameOrigin, sessionUser, signedInRecently } from "../sessions";
import type { LinkStatus } from "../tvlink";
import { escapeHtml, now } from "../util";
import { BRAND } from "./brand";
import { landingBody } from "./landing";
import { messagePage, page, signInButton, steps } from "./layout";

const shortDate = (t: number) => new Date(t).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });

type TvRow = Awaited<ReturnType<typeof listUserTvs>>[number];

async function tvRows(env: Env, tvs: TvRow[]): Promise<string> {
  if (!tvs.length) {
    return `<p class="muted">No TV yet. On your TV, open the ${escapeHtml(BRAND.name)} app, turn on Remote control and scan the code.</p>`;
  }
  const items = await Promise.all(
    tvs.map(async (t) => {
      let st: LinkStatus = { online: false, hello: null };
      try {
        st = await env.TV_LINK.get(env.TV_LINK.idFromName(t.tv_id)).status();
      } catch {
        // offline
      }
      const id = escapeHtml(t.tv_id);
      return `<li>
<div class="row"><strong>${escapeHtml(t.name)}</strong> <span class="pill ${st.online ? "on" : ""}">${st.online ? "online" : "offline"}</span></div>
<p class="muted">${escapeHtml(st.hello?.model ?? t.model ?? "Unknown model")} · id <code>${escapeHtml(t.slug)}</code></p>
<form method="post" action="/tvs/rename" class="row">
<input type="hidden" name="tv_id" value="${id}">
<input name="name" value="${escapeHtml(t.name)}" maxlength="40" aria-label="TV name" required>
<button type="submit">Rename</button>
</form>
<form method="post" action="/tvs/unpair" data-confirm="Unlink ${escapeHtml(t.name)}? Your AI apps will no longer reach it.">
<input type="hidden" name="tv_id" value="${id}">
<button type="submit" class="danger">Unlink</button>
</form>
</li>`;
    }),
  );
  return `<ul class="list">${items.join("")}</ul>`;
}

function appRows(apps: ConnectedApp[]): string {
  if (!apps.length) return `<p class="muted">No AI app connected yet.</p>`;
  const items = apps.map((a) => {
    const title = escapeHtml((a.verified && a.name) || a.host);
    const about = a.verified ? `${escapeHtml(a.host)} · ` : a.name ? `calls itself "<bdi>${escapeHtml(a.name)}</bdi>" (not verified) · ` : "";
    const date = shortDate(a.connectedAt);
    return `<li>
<strong>${title}</strong>
<p class="muted">${about}connected ${date}</p>
<form method="post" action="/apps/disconnect" data-confirm="Disconnect ${title}? It can no longer use your TVs until you connect it again.">
<input type="hidden" name="client_id" value="${escapeHtml(a.clientId)}">
<button type="submit" class="danger">Disconnect</button>
</form>
</li>`;
  });
  return `<ul class="list">${items.join("")}</ul>
<p class="muted">Disconnecting can take about a minute to take effect everywhere.</p>`;
}

const LIFETIME_MS = 50 * 365 * 24 * 3600_000; // Pro for longer than this reads as "for life"

async function planLine(env: Env, user: User): Promise<string> {
  if (isPro(user)) return user.pro_until - now() > LIFETIME_MS ? "Pro for life" : `Pro until ${shortDate(user.pro_until)}`;
  const { used, resetsAt } = await callsToday(env.DB, user.id);
  return `Free: ${used} of ${FREE_CALLS_PER_DAY} relay calls today${used ? `, resets in ${resetsIn(resetsAt)}` : ""}`;
}

const REDEEM_FORM = `<form method="post" action="/plan/redeem">
<label for="code">Have a code?</label>
<input id="code" name="code" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="40" placeholder="PRO-XXXX-XXXX-XXXX" required>
<button type="submit">Redeem</button>
</form>`;

const AI_STEPS = `<ol class="ai">
<li><strong>Claude</strong>Settings › Connectors › Add custom connector › paste URL.</li>
<li><strong>ChatGPT</strong>Settings › Connectors › Developer mode › Create › paste URL.</li>
<li><strong>Gemini</strong>Custom MCP › paste URL › sign in.</li>
</ol>
<p class="try">Then try: "Play lofi on YouTube."</p>`;

export async function accountPage(request: Request, env: Env): Promise<Response> {
  const user = await sessionUser(env.DB, request);
  if (!user) {
    return page("Welcome", landingBody(new URL(request.url).origin, await signupAllowed(env)));
  }
  const url = `${new URL(request.url).origin}/mcp`;
  const [tvs, apps, plan] = await Promise.all([
    listUserTvs(env.DB, user.id),
    connectedApps(env.OAUTH_PROVIDER, user.id),
    planLine(env, user),
  ]);
  const linked = tvs.length
    ? `<p><span class="pill on">● ${escapeHtml(tvs.length === 1 ? tvs[0]!.name : `${tvs.length} TVs`)} linked</span></p>`
    : "";
  const connect = `<section class="card"><h2>Your MCP URL</h2>
<code class="url">${escapeHtml(url)}</code>
<button type="button" class="primary" data-action="copy" data-copy="${escapeHtml(url)}">Copy</button>
</section>
${AI_STEPS}`;
  const intro = tvs.length
    ? `${steps(3)}${linked}<h1>Add your TV to your AI</h1><p class="muted">Hi, ${escapeHtml(user.name)}. Paste this link into your AI app.</p>${connect}`
    : `${steps(2)}<h1>Hi, ${escapeHtml(user.name)}</h1><p>Next: link your TV.</p>`;
  return page(
    tvs.length ? "Add your TV to your AI" : "Your account",
    `${intro}
<section class="card"><h2>Your TVs</h2>${await tvRows(env, tvs)}</section>
${tvs.length ? "" : `<details class="card"><summary>Add your TV to your AI</summary>${connect}</details>`}
<section class="card"><h2>Connected apps</h2>${appRows(apps)}</section>
<section class="card" id="plan"><h2>Plan</h2><p>${plan}</p>${REDEEM_FORM}</section>
<section class="card"><h2>Passkeys</h2>
<p class="muted">Add a passkey on another device or password manager.</p>
<button type="button" data-action="add-passkey">Add a passkey</button>
</section>
<section class="card"><h2>Sign out</h2>
<p class="muted">Everywhere: signs out all browsers and disconnects all AI apps, which must then reconnect. Your TVs stay linked.</p>
<div class="row">
<form method="post" action="/signout"><button type="submit">Sign out</button></form>
<form method="post" action="/signout/everywhere" data-confirm="Sign out everywhere? All browsers are signed out and your AI apps must reconnect.">
<button type="submit" class="danger">Sign out everywhere</button>
</form>
</div>
</section>
<section class="card"><h2>Delete account</h2>
<p class="muted">Deletes your account and passkeys, unlinks your TVs and disconnects your AI apps.</p>
<form method="post" action="/account/delete" data-confirm="Delete ${escapeHtml(user.name)}'s account? This cannot be undone.">
<button type="submit" class="danger">Delete account</button>
</form>
</section>`,
  );
}

async function signedInForm(request: Request, env: Env): Promise<{ user: User; form: FormData } | Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  return { user, form: await request.formData() };
}

const backHome = (headers: Record<string, string> = {}) => new Response(null, { status: 303, headers: { Location: "/", ...headers } });
const SIGNED_OUT = { "Set-Cookie": clearedSessionCookie };

// POST /tvs/rename
export async function renameAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const name = cleanTvName(r.form.get("name"));
  if (!name) return messagePage("Not renamed", "A TV name has 1 to 40 characters.", 400);
  if (!(await renameTv(env.DB, r.user.id, String(r.form.get("tv_id") ?? ""), name))) return messagePage("Not found", "No such TV.", 404);
  return backHome();
}

// POST /tvs/unpair
export async function unpairAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const tvId = String(r.form.get("tv_id") ?? "");
  if (!(await userOwnsTv(env.DB, r.user.id, tvId))) return messagePage("Not found", "No such TV.", 404);
  await unpairTv(env, tvId);
  return backHome();
}

// POST /signout
export async function signOutAction(request: Request, env: Env): Promise<Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  await destroySession(env.DB, request);
  return backHome(SIGNED_OUT);
}

// POST /apps/disconnect
export async function disconnectAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id, String(r.form.get("client_id") ?? ""));
  return backHome();
}

// POST /plan/redeem
export async function redeemAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  if ((await redeem(env.DB, r.user.id, r.form.get("code"))) === null) {
    return messagePage("Not redeemed", "That code did not work: it may be mistyped, used or expired. After 10 wrong codes, wait 15 minutes.", 400);
  }
  return backHome();
}

// POST /signout/everywhere. Sessions go last: if revoking fails, the user is still signed in and can retry.
export async function signOutEverywhereAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id);
  await destroyAllSessions(env.DB, r.user.id);
  return backHome(SIGNED_OUT);
}

// POST /account/delete. The user row goes last: if a step fails, the user is still signed in and can retry.
export async function deleteAccountAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  if (!(await signedInRecently(env.DB, request))) {
    return page(
      "Sign in again",
      `<h1>Sign in again to delete your account</h1>
<section class="card">
<p>Deleting needs a sign-in from the last 10 minutes. Nothing was deleted. Sign in, then press Delete account again.</p>
${signInButton("/")}
</section>
<p><a href="/">Keep my account</a></p>`,
      { status: 403 },
    );
  }
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id);
  for (const tv of await listUserTvs(env.DB, r.user.id)) await unpairTv(env, tv.tv_id);
  await deleteUser(env.DB, r.user.id);
  return messagePage("Account deleted", "Your account and passkeys are deleted, your TVs are unlinked and your AI apps are disconnected.", 200, SIGNED_OUT);
}
