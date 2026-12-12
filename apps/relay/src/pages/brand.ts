// Brand and launch constants: rename or reprice here only. No imports: scripts/paypal-setup.mjs runs this in Node.
export const BRAND = {
  name: "TV MCP",
  tagline: "An MCP server on your Android TV. Drive it from any AI agent.",
} as const;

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

/** Shown next to every paid offer. The owner has not decided: live sales stay closed while either is null. */
export const SALES: { supportEmail: string | null; refundRule: string | null } = {
  supportEmail: null,
  refundRule: null, // one sentence, e.g. "Full refund within 14 days of the first payment."
};
