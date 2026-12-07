// OAuth 2.1 for MCP clients via @cloudflare/workers-oauth-provider: DCR at /register, PKCE, /token + refresh,
// our consent page at /authorize, tokens for the `/mcp` resource. One provider per origin, because the resource
// URL (RFC 9728) must be absolute and the relay may be reached on workers.dev or a custom domain.
import { OAuthProvider } from "@cloudflare/workers-oauth-provider";
import type { AuthProps, Env } from "./env";
import { handleMcp } from "./mcp";
import { GRANTED_SCOPES } from "./pages/authorize";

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
      scopesSupported: [...GRANTED_SCOPES, "offline_access"],
      requiredScopes: GRANTED_SCOPES,
      clientIdMetadataDocumentEnabled: true,
      resourceMetadata: { resource: `${origin}/mcp`, resource_name: "Android TV MCP relay" },
    });
    providers.set(origin, p);
  }
  return p;
}
