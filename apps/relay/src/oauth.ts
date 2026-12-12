// OAuth 2.1 for MCP clients via @cloudflare/workers-oauth-provider: DCR at /register, PKCE, /token + refresh,
// our consent page at /authorize, tokens for the `/mcp` resource. One provider per origin, because the resource
// URL (RFC 9728) must be absolute and the relay may be reached on workers.dev or a custom domain.
import { env as workerEnv } from "cloudflare:workers";
import { OAuthProvider, type ClientRegistrationCallbackOptions, type ClientRegistrationCallbackResult } from "@cloudflare/workers-oauth-provider";
import { rateLimit } from "./db";
import type { AuthProps, Env } from "./env";
import { handleMcp } from "./mcp";
import { GRANTED_SCOPES } from "./pages/authorize";
import { clientIp } from "./util";

const HOUR_S = 3600;
const DAY_S = 24 * HOUR_S;
// Per IP, and generous: AI vendors register many users' clients from shared servers.
export const REGISTER_LIMIT = { count: 60, windowMs: HOUR_S * 1000 };

/** Open DCR stores a client per call. The library's callback has no `env` argument, hence the global one. */
async function limitRegistration({ request }: ClientRegistrationCallbackOptions): Promise<ClientRegistrationCallbackResult | void> {
  const { DB } = workerEnv as unknown as Env;
  if (await rateLimit(DB, `register:${clientIp(request)}`, REGISTER_LIMIT.count, REGISTER_LIMIT.windowMs)) return;
  return { status: 429, code: "temporarily_unavailable", description: "Too many registrations from this address; try again later." };
}

const providers = new Map<string, OAuthProvider<Env>>();

export function oauthProvider(origin: string, defaultHandler: ExportedHandler<Env>): OAuthProvider<Env> {
  let p = providers.get(origin);
  if (!p) {
    p = new OAuthProvider<Env>({
      apiRoute: "/mcp",
      apiHandler: {
        fetch: (request, env, ctx) => handleMcp(request, env as Env, ctx, ctx.props as AuthProps),
      },
      defaultHandler,
      authorizeEndpoint: "/authorize",
      tokenEndpoint: "/token",
      clientRegistrationEndpoint: "/register",
      clientRegistrationCallback: limitRegistration,
      // Sliding expiry: each refresh moves the grant's end to 90 days later, so an app in use never has to reconnect
      // and an abandoned (or forgotten) one lapses. `refreshTokenTTL` alone would cut active users off after 90 days.
      accessTokenTTL: HOUR_S,
      refreshTokenTTL: 90 * DAY_S,
      refreshTokenIdleTTL: 90 * DAY_S,
      scopesSupported: [...GRANTED_SCOPES, "offline_access"],
      requiredScopes: GRANTED_SCOPES,
      clientIdMetadataDocumentEnabled: true,
      resourceMetadata: { resource: `${origin}/mcp`, resource_name: "Android TV MCP relay" },
    });
    providers.set(origin, p);
  }
  return p;
}
