import type { OAuthHelpers } from "@cloudflare/workers-oauth-provider";
import type { TvLink } from "./tvlink";

export interface Env {
  DB: D1Database;
  OAUTH_KV: KVNamespace;
  TV_LINK: DurableObjectNamespace<TvLink>;
  /** Static files from `public/` (the TV APK). */
  ASSETS: Fetcher;
  /** "true": anyone may register an account. The first account ever may always register. */
  ALLOW_SIGNUP?: string;
  /** Paid Pro (src/paypal.ts, src/subscriptions.ts); blank = not configured. "sandbox" or "live". */
  PAYPAL_ENV?: string;
  PAYPAL_PLAN_MONTHLY?: string;
  PAYPAL_PLAN_YEARLY?: string;
  /** Secrets. */
  PAYPAL_CLIENT_ID?: string;
  PAYPAL_CLIENT_SECRET?: string;
  PAYPAL_WEBHOOK_ID?: string;
  /** Encrypts the Tuya Access Secrets users store for IR remotes (src/tuya-link.ts); blank = IR remotes off. Changing
   * it makes the stored secrets unreadable: users then enter them again. */
  TUYA_KEY_SECRET?: string;
  /** Injected by OAuthProvider into the default handler's env. */
  OAUTH_PROVIDER: OAuthHelpers;
}

/** What /authorize stores with each grant; the /mcp handler reads it from ctx.props. */
export interface AuthProps {
  userId: string;
}
