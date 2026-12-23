// `/`: the account page (sign in/up, TVs, connected apps, plan (plan.ts), passkeys, connector URL, sign out, delete) and its actions.
import { cleanTvName, deleteUser, listUserTvs, renameTv, userOwnsTv, type User } from "../db";
import type { Env } from "../env";
import { connectedApps, revokeGrants, type ConnectedApp } from "../grants";
import { unpairTv } from "../pairing";
import { listPasskeys, removePasskey, signupAllowed, type PasskeyRow } from "../passkeys";
import { clearedSessionCookie, destroyAllSessions, destroyOtherSessions, destroySession, sameOrigin, sessionUser } from "../sessions";
import { cancelSubscriptions, liveSubscriptions } from "../subscriptions";
import type { LinkStatus } from "../tvlink";
import { escapeHtml } from "../util";
import { BRAND } from "./brand";
import { shortDate, steps } from "./components";
import { seeOther, signedInForm, staleSignIn } from "./forms";
import { icon, type IconName } from "./icons";
import { irSection } from "./ir";
import { landingBody } from "./landing";
import { paypalDown, planSection } from "./plan";
import { messagePage, page } from "./shell";

type TvRow = Awaited<ReturnType<typeof listUserTvs>>[number];

async function tvList(env: Env, tvs: TvRow[]): Promise<string> {
  if (!tvs.length) return `<p class="muted">No TV linked yet.</p>`;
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
<div class="who">${icon("tv")}<div><strong>${escapeHtml(t.name)}</strong>
<p class="muted">${escapeHtml(st.hello?.model ?? t.model ?? "Unknown model")} · id <code>${escapeHtml(t.slug)}</code></p></div>
<span class="state${st.online ? " on" : ""}">${st.online ? `${icon("check")}Online` : `${icon("offline")}Offline`}</span></div>
<div class="manage">
<details><summary>Rename</summary>
<form method="post" action="/tvs/rename" class="field-row">
<input type="hidden" name="tv_id" value="${id}">
<input name="name" value="${escapeHtml(t.name)}" maxlength="40" aria-label="TV name" required>
<button type="submit">Save</button>
</form></details>
<form method="post" action="/tvs/unpair" data-confirm="Unlink ${escapeHtml(t.name)}? Your AI apps will no longer reach it.">
<input type="hidden" name="tv_id" value="${id}">
<button type="submit" class="danger">Unlink</button>
</form>
</div>
</li>`;
    }),
  );
  return `<ul class="items">${items.join("")}</ul>`;
}

function appList(apps: ConnectedApp[]): string {
  if (!apps.length) return `<p class="muted">No AI app connected yet.</p>`;
  const items = apps.map((a) => {
    const title = escapeHtml((a.verified && a.name) || a.host);
    const about = a.verified ? `${escapeHtml(a.host)} · ` : a.name ? `calls itself "<bdi>${escapeHtml(a.name)}</bdi>" (not verified) · ` : "";
    return `<li>
<div class="who">${icon("ai")}<div><strong>${title}</strong>
<p class="muted">${about}connected ${shortDate(a.connectedAt)}</p></div>
<form method="post" action="/apps/disconnect" data-confirm="Disconnect ${title}? It can no longer use your TVs until you connect it again.">
<input type="hidden" name="client_id" value="${escapeHtml(a.clientId)}">
<button type="submit" class="danger">Disconnect</button>
</form></div>
</li>`;
  });
  return `<ul class="items">${items.join("")}</ul>
<p class="muted">Disconnecting can take about a minute to take effect everywhere.</p>`;
}

/** How to add the relay to an AI app. */
function connectGuide(mcpUrl: string, main: boolean): string {
  const url = escapeHtml(mcpUrl);
  return `<p class="label">Your MCP URL</p>
<div class="copy"><code class="url">${url}</code>
<button type="button"${main ? ' class="primary"' : ""} data-action="copy" data-copy="${url}">${icon("copy")}Copy</button></div>
<dl class="paths">
<div><dt>Claude</dt><dd>Settings › Connectors › Add custom connector › paste URL.</dd></div>
<div><dt>ChatGPT</dt><dd>Settings › Connectors › Developer mode › Create › paste URL.</dd></div>
<div><dt>Gemini</dt><dd>Custom MCP › paste URL › sign in.</dd></div>
</dl>
<p>Then try: "Play lofi on YouTube."</p>`;
}

/** The one thing left to do, or nothing when a TV and an AI app are both there. */
function nextStep(host: string, mcpUrl: string, hasTv: boolean, hasApp: boolean): string {
  if (!hasTv) {
    return `${steps(2)}
<section class="card next"><h2>Link your TV</h2>
<p>On your TV, open the ${escapeHtml(BRAND.name)} app: it shows a code. Scan it with your phone, or type it here.</p>
<a class="btn primary" href="/pair">Enter the TV's code</a>
<p>No app on the TV yet? Open Downloader there and enter <code>${escapeHtml(host)}/apk</code></p>
</section>`;
  }
  if (hasApp) return "";
  return `${steps(3)}
<section class="card next"><h2>Add your TV to your AI</h2>
<p>Paste this link into your AI app.</p>
${connectGuide(mcpUrl, true)}
</section>`;
}

type Section = [id: string, name: string, IconName];

const SECTIONS: Section[] = [
  ["tvs", "TVs", "tv"],
  ["apps", "AI apps", "ai"],
  ["plan", "Plan", "gauge"],
  ["security", "Security", "shield"],
];
/** Only on a relay that offers IR remotes (pages/ir.ts), before Security. */
const IR_SECTION: Section = ["ir", "IR remotes", "remote"];

const sectionNav = (sections: Section[]) =>
  `<nav class="rail" aria-label="Account">${sections.map(([id, name, i]) => `<a href="#${id}">${icon(i)}${name}</a>`).join("")}</nav>`;

/** One row of Security: what it does, and its button. */
const setting = (title: string, text: string, control: string): string =>
  `<li class="setting"><div><h3>${title}</h3><p class="muted">${text}</p></div>${control}</li>`;

/** One row per passkey; Remove only while there is another one to sign in with. */
function passkeyRows(passkeys: PasskeyRow[]): string {
  const only = passkeys.length < 2;
  return passkeys
    .map((p) => {
      const kind = p.device_type === "multiDevice" || p.backed_up ? "Synced" : "This device only";
      const used = p.last_used_at ? `last used ${shortDate(p.last_used_at)}` : "never used to sign in";
      const remove = only
        ? ""
        : `<form method="post" action="/passkeys/remove" data-confirm="Remove the passkey added ${shortDate(p.created_at)}? It can no longer sign in, and your other browsers are signed out.">
<input type="hidden" name="passkey_id" value="${escapeHtml(p.id)}">
<button type="submit" class="danger">Remove</button>
</form>`;
      return setting(`Passkey added ${shortDate(p.created_at)}`, `${kind} · ${used}${only ? ". You need at least one passkey." : ""}`, remove);
    })
    .join("\n");
}

const security = (user: User, passkeys: PasskeyRow[]): string => `<ul class="items">
${setting("Passkeys", "Add a passkey on another device or password manager. Remove one you lost.", `<button type="button" data-action="add-passkey">Add a passkey</button>`)}
${passkeyRows(passkeys)}
${setting("Sign out", "Signs out this browser only.", `<form method="post" action="/signout"><button type="submit">Sign out</button></form>`)}
${setting(
  "Sign out everywhere",
  "Signs out all browsers and disconnects all AI apps, which must then reconnect. Your TVs stay linked.",
  `<form method="post" action="/signout/everywhere" data-confirm="Sign out everywhere? All browsers are signed out and your AI apps must reconnect."><button type="submit" class="danger">Sign out everywhere</button></form>`,
)}
${setting(
  "Delete account",
  `Deletes your account and passkeys, unlinks your TVs and disconnects your AI apps.${liveSubscriptions(user).length ? " Cancels your subscription; Pro ends at once." : ""}`,
  `<form method="post" action="/account/delete" data-confirm="Delete ${escapeHtml(user.name)}'s account? This cannot be undone."><button type="submit" class="danger">Delete account</button></form>`,
)}
</ul>`;

export async function accountPage(request: Request, env: Env): Promise<Response> {
  const user = await sessionUser(env.DB, request);
  const { origin, host } = new URL(request.url);
  if (!user) return page("Welcome", landingBody(origin, await signupAllowed(env)), { layout: "wide", at: "landing", counted: true });

  const mcpUrl = `${origin}/mcp`;
  const [tvs, apps, plan, ir, passkeys] = await Promise.all([
    listUserTvs(env.DB, user.id),
    connectedApps(env.OAUTH_PROVIDER, user.id),
    planSection(env, user),
    irSection(env, user),
    listPasskeys(env.DB, user.id),
  ]);
  const sections = ir ? [...SECTIONS.slice(0, 3), IR_SECTION, ...SECTIONS.slice(3)] : SECTIONS;
  // While adding an AI app is the next step, the guide is up there; otherwise it waits here.
  const guide =
    tvs.length && !apps.length
      ? ""
      : `<details class="more"><summary>Add ${apps.length ? "another" : "an"} AI app</summary>${connectGuide(mcpUrl, false)}</details>`;
  return page(
    "Your account",
    `<div class="account">
${sectionNav(sections)}
<div class="sections">
<h1>Hi, ${escapeHtml(user.name)}</h1>
${nextStep(host, mcpUrl, tvs.length > 0, apps.length > 0)}
<section id="tvs"><h2>TVs</h2><div class="card">${await tvList(env, tvs)}${tvs.length ? `<p class="add"><a class="btn" href="/pair">Link another TV</a></p>` : ""}</div></section>
<section id="apps"><h2>AI apps</h2><div class="card">${appList(apps)}${guide}</div></section>
<section id="plan"><h2>Plan</h2><div class="card">${plan}</div></section>
${ir ? `<section id="ir"><h2>IR remotes</h2><div class="card">${ir}</div></section>` : ""}
<section id="security"><h2>Security</h2><div class="card">${security(user, passkeys)}</div></section>
</div>
</div>`,
    { layout: "wide", at: "account" },
  );
}

const SIGNED_OUT = { "Set-Cookie": clearedSessionCookie };

// POST /tvs/rename
export async function renameAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const name = cleanTvName(r.form.get("name"));
  if (!name) return messagePage("Not renamed", "A TV name has 1 to 40 characters.", 400);
  const tvId = String(r.form.get("tv_id") ?? "");
  if (!(await renameTv(env.DB, r.user.id, tvId, name))) return messagePage("Not found", "No such TV.", 404);
  try {
    await env.TV_LINK.get(env.TV_LINK.idFromName(tvId)).sendName();
  } catch {
    // renamed all the same: the TV gets its name at its next hello
  }
  return seeOther("/");
}

// POST /tvs/unpair
export async function unpairAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const tvId = String(r.form.get("tv_id") ?? "");
  if (!(await userOwnsTv(env.DB, r.user.id, tvId))) return messagePage("Not found", "No such TV.", 404);
  await unpairTv(env, tvId);
  return seeOther("/");
}

// POST /signout
export async function signOutAction(request: Request, env: Env): Promise<Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  await destroySession(env.DB, request);
  return seeOther("/", SIGNED_OUT);
}

// POST /apps/disconnect
export async function disconnectAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id, String(r.form.get("client_id") ?? ""));
  return seeOther("/");
}

// POST /signout/everywhere. Sessions go last: if revoking fails, the user is still signed in and can retry.
export async function signOutEverywhereAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id);
  await destroyAllSessions(env.DB, r.user.id);
  return seeOther("/", SIGNED_OUT);
}

// POST /account/delete. The user row goes last: if a step fails, the user is still signed in and can retry.
export async function deleteAccountAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const stale = await staleSignIn(request, env, "Sign in again to delete your account", "Deleting", "Nothing was deleted", "Delete account", "Keep my account");
  if (stale) return stale;
  try {
    await cancelSubscriptions(env, r.user); // first: a deleted account must never be charged again
  } catch (e) {
    return paypalDown(e, "Not deleted", "PayPal did not confirm that your subscription is cancelled, so nothing was deleted. Try again in a few minutes.");
  }
  await revokeGrants(env.OAUTH_PROVIDER, r.user.id);
  for (const tv of await listUserTvs(env.DB, r.user.id)) await unpairTv(env, tv.tv_id);
  await deleteUser(env.DB, r.user.id);
  return messagePage("Account deleted", "Your account and passkeys are deleted, your TVs are unlinked and your AI apps are disconnected.", 200, { headers: SIGNED_OUT, icon: "check" });
}

// POST /passkeys/remove. Whoever holds the removed passkey may be signed in elsewhere: other sessions end.
export async function removePasskeyAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  const stale = await staleSignIn(request, env, "Sign in again to remove a passkey", "Removing a passkey", "Nothing was removed", "Remove", "Back to my account");
  if (stale) return stale;
  if (!(await removePasskey(env.DB, r.user.id, String(r.form.get("passkey_id") ?? "")))) {
    return messagePage("Not removed", "No such passkey, or it is your only one. You need at least one passkey to sign in.", 400);
  }
  await destroyOtherSessions(env.DB, r.user.id, request);
  return messagePage(
    "Passkey removed",
    "It can no longer sign in. Other browsers were signed out. Check your AI apps on your account page and disconnect any you don't recognise.",
    200,
    { icon: "check" },
  );
}
