// The account page's IR remotes section and its actions: link a Tuya (Smart Life) cloud project, replace its keys,
// unlink it. The tools that use it: ir.ts.
import { rateLimit, type User } from "../db";
import type { Env } from "../env";
import { forgetIrCache } from "../ir";
import { forgetTokens, isRegion, listHubs, REGIONS, TuyaError, type Region } from "../tuya";
import { ACCESS_ID, ACCESS_SECRET, deleteTuyaLink, getTuyaLink, irConfigured, maskedId, regionName, saveTuyaLink } from "../tuya-link";
import { escapeHtml } from "../util";
import { shortDate } from "./components";
import { seeOther, signedInForm } from "./forms";
import { messagePage } from "./shell";

const BACK = { href: "/#ir", label: "Back to IR remotes" };
/** Per user: each try calls Tuya. */
const LINK_LIMIT = { count: 10, windowMs: 15 * 60_000 };

function linkForm(region: Region, button: string): string {
  const options = Object.entries(REGIONS)
    .map(([key, r]) => `<option value="${key}"${key === region ? " selected" : ""}>${escapeHtml(r.name)}</option>`)
    .join("");
  return `<form method="post" action="/ir/link" class="part ir-form">
<label for="ir-region">Data center</label>
<select id="ir-region" name="region">${options}</select>
<label for="ir-id">Access ID</label>
<input id="ir-id" name="access_id" autocomplete="off" spellcheck="false" maxlength="64" required>
<label for="ir-secret">Access Secret</label>
<input id="ir-secret" name="access_secret" type="password" autocomplete="off" spellcheck="false" maxlength="128" required>
<button type="submit" class="primary">${button}</button>
<p class="muted">The relay checks the keys with Tuya before saving. The Access Secret is stored encrypted and never shown again.</p>
</form>`;
}

const HOW = `<details class="more"><summary>How to get the keys</summary>
<ol class="ir-steps">
<li>On <a href="https://platform.tuya.com" rel="noopener">platform.tuya.com</a>, create a Cloud project (Smart Home). Pick the data center where your Smart Life account is.</li>
<li>Authorize the API service <strong>IR Control Hub Open Service</strong>.</li>
<li>Under Devices › Link App Account, scan the code with the Smart Life app. Set the IR hub and its remotes to <strong>Controllable</strong>.</li>
<li>Copy the Access ID and Access Secret from the project's Overview.</li>
</ol></details>`;

/** The section, or nothing when this relay does not offer IR remotes. */
export async function irSection(env: Env, user: User): Promise<string> {
  if (!irConfigured(env)) return "";
  const link = await getTuyaLink(env.DB, user.id);
  const intro = `<p>Control a TV, set-top box or air conditioner through a Smart Life (Tuya) IR hub, even when the TV is off. Your AI app gets the tools <code>ir_remotes</code>, <code>ir_send</code>, <code>ir_channel</code> and <code>ir_ac</code>.</p>`;
  if (!link) return `${intro}${HOW}${linkForm("eu", "Link IR hub")}`;
  return `<p class="plan-line"><strong>Linked</strong> to Tuya project <code>${escapeHtml(maskedId(link.accessId))}</code>, ${escapeHtml(regionName(link.region))}, since ${shortDate(link.createdAt)}.</p>
<p class="muted">Start a new chat in your AI app to see the IR tools. Commands go from the relay to Tuya's cloud.</p>
<details class="more"><summary>Replace the keys</summary>${linkForm(link.region, "Save new keys")}</details>
<form method="post" action="/ir/unlink" class="part" data-confirm="Unlink the IR hub? Your AI apps lose the IR tools; the keys are deleted from the relay."><button type="submit" class="danger">Unlink IR hub</button></form>`;
}

// POST /ir/link
export async function irLinkAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  if (!irConfigured(env)) return messagePage("Not available", "This relay does not offer IR remotes.", 404);
  const region = r.form.get("region");
  const accessId = String(r.form.get("access_id") ?? "").trim();
  const secret = String(r.form.get("access_secret") ?? "").trim();
  if (!isRegion(region) || !ACCESS_ID.test(accessId) || !ACCESS_SECRET.test(secret)) {
    return messagePage("Not linked", "Pick a data center and paste the Access ID and Access Secret from the Tuya project's Overview. Nothing was saved.", 400, { action: BACK });
  }
  if (!(await rateLimit(env.DB, `tuya_link:${r.user.id}`, LINK_LIMIT.count, LINK_LIMIT.windowMs))) {
    return messagePage("Too many tries", "Wait 15 minutes, then try again. Nothing was saved.", 429, { action: BACK });
  }
  const keys = { region, accessId, secret };
  forgetTokens();
  let hubs;
  try {
    hubs = await listHubs(keys);
  } catch (e) {
    if (!(e instanceof TuyaError)) throw e;
    const why = e.code ? `Tuya said: ${e.message} (code ${e.code}).` : `Tuya did not answer (${e.message}).`;
    return messagePage("Not linked", `${why} Check the Access ID, the Access Secret and the data center. Nothing was saved.`, 400, { action: BACK });
  }
  if (!hubs.length) {
    return messagePage(
      "Not linked",
      `The keys work, but Tuya shows no IR hub in this project in ${regionName(region)}. Link your Smart Life account to the project (Devices › Link App Account), or pick the data center your account is in. Nothing was saved.`,
      400,
      { action: BACK },
    );
  }
  await saveTuyaLink(env, r.user.id, keys);
  forgetIrCache(r.user.id);
  return seeOther("/#ir");
}

// POST /ir/unlink
export async function irUnlinkAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  await deleteTuyaLink(env.DB, r.user.id);
  forgetIrCache(r.user.id);
  return seeOther("/#ir");
}
