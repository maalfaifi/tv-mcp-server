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
  /** Injected by OAuthProvider into the default handler's env. */
  OAUTH_PROVIDER: OAuthHelpers;
}

/** What /authorize stores with each grant; the /mcp handler reads it from ctx.props. */
export interface AuthProps {
  userId: string;
}
