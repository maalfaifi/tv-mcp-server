// Pieces shared by several pages. Arguments named `html` are inserted as they are: escape them first.
import { escapeHtml } from "../util";
import { icon, type IconName } from "./icons";

/** `12 Dec 2026` */
export const shortDate = (t: number) => new Date(t).toLocaleDateString("en-GB", { day: "numeric", month: "short", year: "numeric" });

/** 3-step progress: 1 sign in, 2 link TV, 3 add to AI. `at` = current step. */
export function steps(at: 1 | 2 | 3): string {
  const names = ["Sign in", "Link TV", "Add to AI"];
  return `<ol class="steps" aria-label="Progress">${names
    .map((n, i) => `<li${i + 1 < at ? ' class="done"' : i + 1 === at ? ' class="now" aria-current="step"' : ""}>${n}</li>`)
    .join("")}</ol>`;
}

/** A warning the person must see before acting. */
export const warning = (html: string): string => `<div class="warning">${icon("alert")}<div>${html}</div></div>`;

export const iconList = (items: [IconName, html: string][]): string =>
  `<ul class="icon-list">${items.map(([name, html]) => `<li>${icon(name)}<div>${html}</div></li>`).join("")}</ul>`;

/** Once signed in, the script opens `next`, or reloads the page (do not omit `next` on a POST's response). */
export function signInButton(next?: string): string {
  return `<button type="button" class="primary full" data-action="login"${next ? ` data-next="${escapeHtml(next)}"` : ""}>Sign in with a passkey</button>`;
}

/** Asks for a fresh sign-in (sessions.ts RECENT_MINUTES). `next`: see signInButton; `back`: label of a link to `/`. */
export function signInAgain(heading: string, text: string, next?: string, back?: string): string {
  return `<h1>${escapeHtml(heading)}</h1>
<p class="lead">${escapeHtml(text)}</p>
<section class="card">
${signInButton(next)}
${back ? `<a class="btn full" href="/">${escapeHtml(back)}</a>` : ""}
</section>`;
}

/** Passkey sign-in, plus sign-up when allowed. */
export function signInBlock(signupOpen: boolean, intro: string): string {
  const signup = signupOpen
    ? `<section class="card">
<h2>New here?</h2>
<label for="signup-name">Your name</label>
<input id="signup-name" autocomplete="name" maxlength="60" placeholder="e.g. Sam">
<button type="button" class="full" data-action="signup">Create account with a passkey</button>
</section>`
    : "";
  return `<p class="lead">${escapeHtml(intro)}</p>
<div class="auth">
<section class="card">
<h2>Welcome back</h2>
<p class="muted">A passkey uses your fingerprint, face or screen lock. No password.</p>
${signInButton()}
</section>
${signup}
</div>`;
}
