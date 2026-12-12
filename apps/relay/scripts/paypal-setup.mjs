#!/usr/bin/env node
// Owner tool: creates what selling Pro needs in PayPal (product, two plans, webhook) and prints the ids to configure.
// Safe to rerun: it reuses what exists. Guide: docs/guides/deploy-relay.md#paid-pro-paypal.
import { readFileSync } from "node:fs";
import { parseArgs, parseEnv } from "node:util";
import { BRAND, priceLabel, PRICES } from "../src/pages/brand.ts";
import { paypalApi, PayPalError } from "../src/paypal.ts";

const USAGE = `Usage: node scripts/paypal-setup.mjs --sandbox|--live [--webhook https://<relay>]

PAYPAL_CLIENT_ID and PAYPAL_CLIENT_SECRET come from the environment, else from apps/relay/.dev.vars.
Without --webhook no webhook is made (PayPal cannot reach localhost).`;

class UsageError extends Error {}

/** Our own id, so a rerun finds it. */
const PRODUCT_ID = "TVMCP-RELAY-PRO";
const EVENTS = [
  ...["ACTIVATED", "UPDATED", "CANCELLED", "SUSPENDED", "EXPIRED", "PAYMENT.FAILED"].map((e) => `BILLING.SUBSCRIPTION.${e}`),
  "PAYMENT.SALE.COMPLETED",
];

/** The price is in the name: after a price change a rerun makes a new plan, and old subscribers keep their price. */
export const planName = (plan) => `${BRAND.name} Pro ${plan}, $${PRICES[plan].toFixed(2)}`;

export const planBody = (plan) => ({
  product_id: PRODUCT_ID,
  name: planName(plan),
  description: `${priceLabel(plan)}, renews until cancelled`,
  billing_cycles: [
    {
      frequency: { interval_unit: plan === "yearly" ? "YEAR" : "MONTH", interval_count: 1 },
      tenure_type: "REGULAR",
      sequence: 1,
      total_cycles: 0, // endless
      pricing_scheme: { fixed_price: { value: PRICES[plan].toFixed(2), currency_code: "USD" } },
    },
  ],
  // PayPal retries a failed payment twice in 10 days. Then stop: never bill later for time without Pro.
  payment_preferences: { auto_bill_outstanding: false, payment_failure_threshold: 1 },
});

async function ensureProduct(api) {
  try {
    await api("GET", `/v1/catalogs/products/${PRODUCT_ID}`);
  } catch (e) {
    if (!(e instanceof PayPalError) || e.status !== 404) throw e;
    // SERVICE, not DIGITAL: people pay for use of a hosted relay; nothing is delivered to keep.
    await api("POST", "/v1/catalogs/products", { id: PRODUCT_ID, name: `${BRAND.name} Pro`, description: "Unlimited use of the hosted relay", type: "SERVICE" });
  }
}

async function ensurePlans(api) {
  const existing = [];
  for (let page = 1; ; page++) {
    const { plans = [] } = (await api("GET", `/v1/billing/plans?product_id=${PRODUCT_ID}&page_size=20&page=${page}`)) ?? {};
    existing.push(...plans);
    if (plans.length < 20) break;
  }
  const ids = {};
  for (const plan of Object.keys(PRICES)) {
    const found = existing.find((p) => p.name === planName(plan) && p.status === "ACTIVE");
    ids[plan] = (found ?? (await api("POST", "/v1/billing/plans", planBody(plan)))).id;
  }
  return ids;
}

async function ensureWebhook(api, url) {
  const event_types = EVENTS.map((name) => ({ name }));
  const { webhooks = [] } = (await api("GET", "/v1/notifications/webhooks")) ?? {};
  const found = webhooks.find((w) => w.url === url);
  if (!found) return (await api("POST", "/v1/notifications/webhooks", { url, event_types })).id;
  const has = new Set(found.event_types?.map((e) => e.name));
  if (!EVENTS.every((e) => has.has(e))) {
    await api("PATCH", `/v1/notifications/webhooks/${found.id}`, [{ op: "replace", path: "/event_types", value: event_types }]);
  }
  return found.id;
}

/** Creates what is missing through `api(method, path, body)`; returns the settings to configure. */
export async function setUp(api, relay) {
  await ensureProduct(api);
  const { monthly, yearly } = await ensurePlans(api);
  const settings = { PAYPAL_PLAN_MONTHLY: monthly, PAYPAL_PLAN_YEARLY: yearly };
  if (relay) settings.PAYPAL_WEBHOOK_ID = await ensureWebhook(api, `${relay}/paypal/webhook`);
  return settings;
}

export function relayOrigin(raw) {
  if (raw === undefined) return null;
  const url = URL.canParse(raw) ? new URL(raw) : null;
  if (url?.protocol !== "https:" || url.hostname === "localhost") throw new UsageError("--webhook must be a public https address.");
  return url.origin;
}

/** Reads only the two names it needs. */
function credentials() {
  let file = {};
  try {
    file = parseEnv(readFileSync(new URL("../.dev.vars", import.meta.url), "utf8"));
  } catch (e) {
    if (e.code !== "ENOENT") throw e;
  }
  const { PAYPAL_CLIENT_ID = file.PAYPAL_CLIENT_ID, PAYPAL_CLIENT_SECRET = file.PAYPAL_CLIENT_SECRET } = process.env;
  if (!PAYPAL_CLIENT_ID || !PAYPAL_CLIENT_SECRET) throw new UsageError("PAYPAL_CLIENT_ID or PAYPAL_CLIENT_SECRET is missing.");
  return { PAYPAL_CLIENT_ID, PAYPAL_CLIENT_SECRET };
}

async function main(argv) {
  const boolean = { type: "boolean" };
  const { values } = parseArgs({ args: argv, options: { sandbox: boolean, live: boolean, webhook: { type: "string" } } });
  if (!!values.sandbox === !!values.live) throw new UsageError("Pass exactly one of --sandbox and --live.");
  const relay = relayOrigin(values.webhook);
  const PAYPAL_ENV = values.live ? "live" : "sandbox";
  const env = { PAYPAL_ENV, ...credentials() };
  const settings = { PAYPAL_ENV, ...(await setUp((method, path, body) => paypalApi(env, method, path, body), relay)) };
  // The relay sells only with every setting present; on localhost the return page does the webhook's work.
  if (!relay && values.sandbox) settings.PAYPAL_WEBHOOK_ID = "none";
  for (const [name, value] of Object.entries(settings)) console.log(`${name}="${value}"`);
  if (!relay) console.error(values.live ? "No webhook: rerun with --webhook before selling." : "No webhook: fine on localhost only.");
}

if (import.meta.main) {
  main(process.argv.slice(2)).catch((e) => {
    const usage = e instanceof UsageError || e.code?.startsWith("ERR_PARSE_ARGS");
    console.error(usage ? `${e.message}\n\n${USAGE}` : e.message);
    process.exitCode = 1;
  });
}
