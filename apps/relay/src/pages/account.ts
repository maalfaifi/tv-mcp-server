// `/`: the account page (sign in/up, TVs, rename, unpair, passkeys, connector URL, sign out).
import { cleanTvName, listUserTvs, renameTv, userOwnsTv, type User } from "../db";
import type { Env } from "../env";
import { unpairTv } from "../pairing";
import { signupAllowed } from "../passkeys";
import { destroySession, sameOrigin, sessionUser } from "../sessions";
import type { LinkStatus } from "../tvlink";
import { escapeHtml } from "../util";
import { messagePage, page, signInBlock } from "./layout";

async function tvRows(env: Env, user: User): Promise<string> {
  const tvs = await listUserTvs(env.DB, user.id);
  if (!tvs.length) {
    return `<p class="muted">No TV yet. On the TV, open the TV MCP server app, turn on Remote control and scan the code.</p>`;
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
<p class="muted">tv: <code>${escapeHtml(t.slug)}</code> · ${escapeHtml(st.hello?.model ?? t.model ?? "unknown model")} · contract ${escapeHtml(st.hello?.contract ?? t.contract ?? "?")}</p>
<form method="post" action="/tvs/rename" class="row">
<input type="hidden" name="tv_id" value="${id}">
<input name="name" value="${escapeHtml(t.name)}" maxlength="40" aria-label="TV name" required>
<button type="submit">Rename</button>
</form>
<form method="post" action="/tvs/unpair" data-confirm="Unpair ${escapeHtml(t.name)}? Claude will no longer reach it.">
<input type="hidden" name="tv_id" value="${id}">
<button type="submit" class="danger">Unpair</button>
</form>
</li>`;
    }),
  );
  return `<ul class="tvs">${items.join("")}</ul>`;
}

export async function accountPage(request: Request, env: Env): Promise<Response> {
  const user = await sessionUser(env.DB, request);
  if (!user) {
    return page("TV relay", `<h1>TV relay</h1>${signInBlock(await signupAllowed(env), "Control your Android TV from Claude, anywhere.")}`);
  }
  const mcpUrl = `${new URL(request.url).origin}/mcp`;
  return page(
    "TV relay",
    `<h1>Hi, ${escapeHtml(user.name)}</h1>
<section class="card"><h2>Your TVs</h2>${await tvRows(env, user)}</section>
<section class="card"><h2>Connect Claude</h2>
<p class="muted">In Claude, add a custom connector with this URL, then tap Connect and approve.</p>
<code class="url">${escapeHtml(mcpUrl)}</code>
<button type="button" data-action="copy" data-copy="${escapeHtml(mcpUrl)}">Copy URL</button>
</section>
<section class="card"><h2>Passkeys</h2>
<p class="muted">Add a passkey on another device or password manager.</p>
<button type="button" data-action="add-passkey">Add a passkey</button>
</section>
<form method="post" action="/signout"><button type="submit">Sign out</button></form>`,
  );
}

async function signedInForm(request: Request, env: Env): Promise<{ user: User; form: FormData } | Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  return { user, form: await request.formData() };
}

const backHome = () => new Response(null, { status: 303, headers: { Location: "/" } });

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
  return new Response(null, { status: 303, headers: { Location: "/", "Set-Cookie": await destroySession(env.DB, request) } });
}
