// Brand and launch constants: rename or reprice here only. No imports: scripts/paypal-setup.mjs runs this in Node.
export const BRAND = {
  name: "AskRemote",
  /** The landing page headline. */
  tagline: "An MCP server for your Android TV",
  /** The line under the headline, and the default description in search results. */
  description: "AskRemote lets your AI agent read the TV's screen and press its remote, at home or from anywhere.",
  /** Public source code (MIT). */
  source: "https://github.com/maalfaifi/tv-mcp-server",
  /** Signed TV app downloads with checksums. `/apk` stays for typing into the TV's Downloader. */
  releases: "https://github.com/maalfaifi/tv-mcp-server/releases/latest",
} as const;

/** The one public contact: support and /.well-known/security.txt. Forwarded by Cloudflare Email Routing; never a personal address. */
export const CONTACT_EMAIL = "support@askremote.app";

/** How Pro is sold while subscriptions are closed (`salesOpen` in ../subscriptions.ts). */
export const PRO_PRICE = "By code only";

/** Pro by subscription, USD per billing period. After a change, rerun scripts/paypal-setup.mjs. */
export const PRICES = { yearly: 29, monthly: 3.99 } as const;
export type Plan = keyof typeof PRICES;

/** `$29/year` */
export function priceLabel(plan: Plan): string {
  return `$${PRICES[plan].toFixed(2).replace(".00", "")}/${plan === "yearly" ? "year" : "month"}`;
}

/** Whole percent saved by paying yearly, rounded down. */
export const YEARLY_SAVING = Math.floor(100 * (1 - PRICES.yearly / (12 * PRICES.monthly)));

/** Shown next to every paid offer. Live sales stay closed while either is null. */
export const SALES: { supportEmail: string | null; refundRule: string | null } = {
  supportEmail: CONTACT_EMAIL,
  refundRule: "Full refund within 14 days of your first payment.",
};
