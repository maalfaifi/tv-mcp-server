// What every form action of a signed-in person starts and ends with.
import type { User } from "../db";
import type { Env } from "../env";
import { sameOrigin, sessionUser } from "../sessions";
import { messagePage } from "./shell";

export async function signedInForm(request: Request, env: Env): Promise<{ user: User; form: FormData } | Response> {
  if (!sameOrigin(request)) return messagePage("Refused", "This request did not come from this site.", 403);
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in again.", 401);
  return { user, form: await request.formData() };
}

export const seeOther = (location: string, headers: Record<string, string> = {}) => new Response(null, { status: 303, headers: { Location: location, ...headers } });
