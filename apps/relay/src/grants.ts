// The user's OAuth grants: which AI apps are connected, and revoking them. The OAuth library keeps grants and tokens
// in KV, which is eventually consistent: another Cloudflare location may accept a revoked token for about a minute.
import type { ConsentDescription, GrantSummary, OAuthHelpers } from "@cloudflare/workers-oauth-provider";

/** Who the user approved, stored as the grant's metadata. `name` is the app's own claim; `verified`: it owns `host`. */
export interface AppIdentity {
  host: string;
  name: string | null;
  verified: boolean;
}

export interface ConnectedApp extends AppIdentity {
  clientId: string;
  /** Epoch milliseconds of the latest approval. */
  connectedAt: number;
}

const MAX_NAME = 60; // a client chooses its own name: keep it from filling the page

export function appIdentity(d: ConsentDescription): AppIdentity {
  return { host: d.clientDomain ?? d.redirectHost, name: d.clientName.slice(0, MAX_NAME), verified: !!d.clientDomain };
}

/** Grants from before 2026-12-12 have no identity in their metadata: fall back to the redirect host. */
function grantIdentity(g: GrantSummary): AppIdentity {
  const m = g.metadata as Partial<AppIdentity> | undefined;
  if (m?.host) return { host: m.host, name: m.name ?? null, verified: !!m.verified };
  const host = g.redirectUri && URL.canParse(g.redirectUri) ? new URL(g.redirectUri).hostname : g.clientId;
  return { host, name: null, verified: false };
}

async function listGrants(oauth: OAuthHelpers, userId: string): Promise<GrantSummary[]> {
  const grants: GrantSummary[] = [];
  let cursor: string | undefined;
  do {
    const page = await oauth.listUserGrants(userId, { cursor });
    grants.push(...page.items);
    cursor = page.cursor;
  } while (cursor);
  return grants;
}

/** One entry per client (a client may hold several grants), latest approval first. */
export async function connectedApps(oauth: OAuthHelpers, userId: string): Promise<ConnectedApp[]> {
  const apps = new Map<string, ConnectedApp>();
  for (const g of (await listGrants(oauth, userId)).sort((a, b) => b.createdAt - a.createdAt)) {
    if (!apps.has(g.clientId)) apps.set(g.clientId, { ...grantIdentity(g), clientId: g.clientId, connectedAt: g.createdAt * 1000 });
  }
  return [...apps.values()];
}

/** Revokes the user's grants and their tokens: one client's, or all of them. Safe to repeat. */
export async function revokeGrants(oauth: OAuthHelpers, userId: string, clientId?: string): Promise<void> {
  const grants = await listGrants(oauth, userId);
  await Promise.all(grants.filter((g) => clientId === undefined || g.clientId === clientId).map((g) => oauth.revokeGrant(g.id, userId)));
}
