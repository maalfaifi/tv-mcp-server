// Pro bought through PayPal. PayPal is the source of truth: `syncSubscription` copies one subscription's state into D1,
// and the webhook, the return page, cancelling and the daily job all go through it, so the order and number of messages
// do not matter. What it gives the user: plans.ts. Design: docs/architecture/subscriptions-proposal.md#payments.
import type { Subscription, User } from "./db";
import type { Env } from "./env";
import { PRICES, SALES, type Plan } from "./pages/brand";
import { cancelSubscription, getSubscription, paypalConfigured, PayPalError } from "./paypal";
import { now } from "./util";

const STORED: readonly string[] = ["ACTIVE", "SUSPENDED", "CANCELLED", "EXPIRED"] satisfies Subscription["status"][];
const OVERDUE_PER_DAY = 20; // daily job; a Worker run has a limited number of requests

export const isPlan = (v: unknown): v is Plan => typeof v === "string" && Object.hasOwn(PRICES, v);
export const planId = (env: Env, plan: Plan): string => (plan === "yearly" ? env.PAYPAL_PLAN_YEARLY : env.PAYPAL_PLAN_MONTHLY) ?? "";

/** Whether new subscriptions are offered. Existing ones work (webhook, cancelling) as long as PayPal is configured. */
export function salesOpen(env: Env): boolean {
  const configured = paypalConfigured(env) && !!env.PAYPAL_WEBHOOK_ID && !!planId(env, "monthly") && !!planId(env, "yearly");
  return configured && (env.PAYPAL_ENV === "sandbox" || (!!SALES.supportEmail && !!SALES.refundRule));
}

/** Subscriptions that may still charge the person. */
export const liveSubscriptions = (user: User): Subscription[] => user.subscriptions.filter((s) => isLive(s.status));
const isLive = (status: string): boolean => status === "ACTIVE" || status === "SUSPENDED";

/** One calendar month or year (UTC) after a payment; 31 January → the last day of February. */
export function paidUntil(paidAt: number, plan: Plan): number {
  const d = new Date(paidAt);
  const day = d.getUTCDate();
  d.setUTCMonth(d.getUTCMonth() + (plan === "yearly" ? 12 : 1));
  if (d.getUTCDate() !== day) d.setUTCDate(0); // ran into the next month
  return d.getTime();
}

/** The plan of a subscription on sale now, or of one we already stored (its PayPal plan may since have been replaced). */
async function planOf(env: Env, id: string, paypalPlanId: string): Promise<Plan | null> {
  const plan = (Object.keys(PRICES) as Plan[]).find((p) => paypalPlanId && planId(env, p) === paypalPlanId);
  return plan ?? env.DB.prepare("SELECT plan FROM subscriptions WHERE id = ?").bind(id).first<Plan>("plan");
}

/**
 * Reads the subscription from PayPal and stores its state. Returns what is stored, "pending" when the person has not
 * finished approving it, or null when it is not ours (or not `onlyFor`'s). Throws PayPalError when PayPal is down.
 */
export async function syncSubscription(env: Env, id: string, onlyFor?: string): Promise<Subscription | "pending" | null> {
  const remote = await getSubscription(env, id);
  if (!remote || !/^usr_[\w-]{1,64}$/.test(remote.customId) || (onlyFor && remote.customId !== onlyFor)) return null;
  const plan = await planOf(env, id, remote.planId);
  if (!plan) return null;
  if (!STORED.includes(remote.status)) return "pending";

  // A late answer never takes back paid time or revives an ended subscription (PayPal cannot revive one either).
  const stored = await env.DB.prepare(
    `INSERT INTO subscriptions (id, user_id, plan, status, paid_until, created_at, updated_at)
     SELECT ?1, u.id, ?3, ?4, ?5, ?6, ?6 FROM users u WHERE u.id = ?2
     ON CONFLICT (id) DO UPDATE SET
       status = CASE WHEN subscriptions.status IN ('CANCELLED', 'EXPIRED') THEN subscriptions.status ELSE excluded.status END,
       paid_until = NULLIF(MAX(COALESCE(subscriptions.paid_until, 0), COALESCE(excluded.paid_until, 0)), 0),
       updated_at = excluded.updated_at
     RETURNING id, plan, status, paid_until`,
  )
    .bind(id, remote.customId, plan, remote.status, remote.lastPaymentAt && paidUntil(remote.lastPaymentAt, plan), now())
    .first<Subscription>();
  if (stored) return stored;

  // The user is gone: approved while the account was being deleted.
  if (isLive(remote.status)) {
    await cancelSubscription(env, id);
    console.error(JSON.stringify({ event: "subscription_without_user", subscription: id, action: "cancelled; refund it in PayPal" }));
  }
  return null;
}

/** Cancels everything that may still charge the user. Throws PayPalError unless PayPal confirmed all of it. */
export async function cancelSubscriptions(env: Env, user: User): Promise<void> {
  for (const { id } of liveSubscriptions(user)) {
    const accepted = await cancelSubscription(env, id);
    const after = await syncSubscription(env, id);
    if (!accepted && after && after !== "pending" && isLive(after.status)) throw new PayPalError("cancel refused");
  }
}

/** Daily: asks again about active subscriptions whose paid time is over, in case a renewal's webhook was missed. */
export async function syncOverdue(env: Env): Promise<void> {
  if (!paypalConfigured(env)) return;
  const { results } = await env.DB.prepare(
    "SELECT id FROM subscriptions WHERE status = 'ACTIVE' AND COALESCE(paid_until, 0) < ? ORDER BY updated_at LIMIT ?",
  )
    .bind(now(), OVERDUE_PER_DAY)
    .all<{ id: string }>();
  for (const { id } of results) {
    await syncSubscription(env, id).catch((e: unknown) => {
      if (!(e instanceof PayPalError)) throw e;
      console.error(e.message);
    });
  }
}
