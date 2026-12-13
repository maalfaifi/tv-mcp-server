// What every form action of a signed-in person starts and ends with.
import type { User } from "../db";
import type { Env } from "../env";
import { RECENT_MINUTES, sameOrigin, sessionUser, signedInRecently } from "../sessions";
import { signInAgain } from "./components";
import { messagePage, page } from "./shell";

export async function signedInForm(request: Request, env: Env): Promise<{ user: User; form: FormData } | Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  return { user, form: await request.formData() };
}

/**
 * For sensitive actions: null when this browser signed in within RECENT_MINUTES, else a "Sign in again" page.
 * `what` = "Deleting your account", `undone` = "Nothing was deleted", `button` = the button to press again.
 */
export async function staleSignIn(request: Request, env: Env, heading: string, what: string, undone: string, button: string, back: string): Promise<Response | null> {
  if (await signedInRecently(env.DB, request)) return null;
  const text = `${what} needs a sign-in from the last ${RECENT_MINUTES} minutes. ${undone}. Sign in, then press ${button} again.`;
  return page("Sign in again", signInAgain(heading, text, "/", back), { status: 403 });
}

export const seeOther = (location: string, headers: Record<string, string> = {}) => new Response(null, { status: 303, headers: { Location: location, ...headers } });
