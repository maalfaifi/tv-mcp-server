// The account page's Plan section and its actions: redeem a code, subscribe on PayPal, come back from it, cancel.
import { rateLimit, type Subscription, type User } from "../db";
import type { Env } from "../env";
import { createSubscription, isSubscriptionId, PayPalError } from "../paypal";
import { callsToday, couponWouldBeWasted, FREE_CALLS_PER_DAY, isForLife, isPro, proUntil, redeem, resetsIn, subscriptionProUntil } from "../plans";
import { sessionUser } from "../sessions";
import { cancelSubscriptions, isPlan, liveSubscriptions, planId, salesOpen, syncSubscription } from "../subscriptions";
import { escapeHtml, now } from "../util";
import { BRAND, priceLabel, SALES, YEARLY_SAVING } from "./brand";
import { shortDate } from "./components";
import { seeOther, signedInForm } from "./forms";
import { messagePage } from "./shell";

const PLAN_SECTION = "/#plan";
const TO_PLAN = { href: PLAN_SECTION, label: "Back to your plan" };
const PAYPAL_LIMIT = { count: 20, windowMs: 3600_000 }; // per user: requests that make us call PayPal

async function status(env: Env, user: User): Promise<string> {
  if (isPro(user)) {
    const until = proUntil(user);
    const live = liveSubscriptions(user);
    const renews = live.some((s) => s.status === "ACTIVE");
    const ends = !live.length && until > (user.pro_until ?? 0) ? ", will not renew" : "";
    const line = isForLife(user) ? "Pro for life" : renews ? "Pro" : `Pro until ${shortDate(until)}${ends}`;
    return `<p class="plan-line"><strong>${line}</strong></p><p class="muted">Unlimited relay calls.</p>`;
  }
  const { used, resetsAt } = await callsToday(env.DB, user.id);
  return `<p class="plan-line" id="usage">Free: ${used} of ${FREE_CALLS_PER_DAY} relay calls today${used ? `, resets in ${resetsIn(resetsAt)}` : ""}</p>
<progress max="${FREE_CALLS_PER_DAY}" value="${used}" aria-labelledby="usage"></progress>
<p class="muted">Pro has no daily limit. <a href="/pricing">Compare plans</a></p>`;
}

function describe(s: Subscription): string {
  const name = s.plan === "yearly" ? "Yearly subscription" : "Monthly subscription";
  if (s.status === "SUSPENDED") return `${name}: PayPal stopped it because a payment failed. Cancel it here; you can then subscribe again.`;
  if (s.paid_until === null) return `${name}: PayPal is still confirming your payment. Pro starts when it is confirmed.`;
  if (s.paid_until > now()) return `${name}, renews on ${shortDate(s.paid_until)}. You pay on PayPal.`;
  if (subscriptionProUntil(s) > now()) return `${name}: PayPal is still confirming your renewal. Pro stays on until ${shortDate(subscriptionProUntil(s))}.`;
  return `${name}: your renewal is not paid. Check your payment method on PayPal, or cancel here and subscribe again.`;
}

function current(live: Subscription[]): string {
  const paid = Math.max(...live.map((s) => s.paid_until ?? 0));
  const keep = paid > now() ? ` You keep Pro until ${shortDate(paid)}.` : "";
  const all = live.length > 1 ? `all ${live.length} subscriptions` : "subscription";
  return `<div class="part">
${live.map((s) => `<p>${describe(s)}</p>`).join("\n")}
<form method="post" action="/plan/cancel" data-confirm="Cancel ${all}? It will not renew.${keep}"><button type="submit" class="danger">Cancel ${all}</button></form>
</div>`;
}

function subscribeForm(user: User): string {
  const option = (plan: "yearly" | "monthly", name: string, note: string) =>
    `<label class="check"><input type="radio" name="plan" value="${plan}"${plan === "yearly" ? " checked" : ""}><span><strong>${name}: ${priceLabel(plan)}</strong>${note}</span></label>`;
  const overlap = isPro(user) ? `<p>You already have Pro until ${shortDate(proUntil(user))}. A subscription is charged today and does not add to that time.</p>` : "";
  const terms = [SALES.refundRule, SALES.supportEmail && `Questions: ${SALES.supportEmail}`].filter(Boolean).join(" ");
  return `<form method="post" action="/plan/subscribe" class="part subscribe">
<h3>Get Pro</h3>
${overlap}
${option("yearly", "Yearly", ` Save ${YEARLY_SAVING}%`)}
${option("monthly", "Monthly", "")}
<button type="submit" class="primary">Subscribe with PayPal</button>
<p class="muted">You pay on PayPal, in US dollars. Charged today, then again every year or every month, as chosen, until you cancel. Cancel here at any time: you keep Pro for the time you paid for. <a href="/terms">Terms</a>${terms ? ` ${escapeHtml(terms)}` : ""}</p>
</form>`;
}

const REDEEM_FORM = `<form method="post" action="/plan/redeem" class="part">
<label for="code">Have a code?</label>
<div class="field-row">
<input id="code" name="code" autocomplete="off" autocapitalize="characters" spellcheck="false" maxlength="40" placeholder="PRO-XXXX-XXXX-XXXX" required>
<button type="submit">Redeem</button>
</div>
</form>`;
const KEEP_CODE = `<p class="part muted">Have a code? Keep it until your subscription has ended: used now, its days would be wasted.</p>`;

export async function planSection(env: Env, user: User): Promise<string> {
  const live = liveSubscriptions(user);
  const subscription = live.length ? current(live) : salesOpen(env) && !isForLife(user) ? subscribeForm(user) : "";
  return `${await status(env, user)}${subscription}${couponWouldBeWasted(user) ? KEEP_CODE : REDEEM_FORM}`;
}

/** PayPal gave no usable answer: log it and tell the person calmly. Other errors are bugs and go on. */
export function paypalDown(e: unknown, title: string, message: string): Response {
  if (!(e instanceof PayPalError)) throw e;
  console.error(e.message);
  return messagePage(title, message, 503, { action: TO_PLAN });
}

const mayCallPayPal = (env: Env, user: User) => rateLimit(env.DB, `paypal:${user.id}`, PAYPAL_LIMIT.count, PAYPAL_LIMIT.windowMs);

// POST /plan/redeem
export async function redeemAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  if (couponWouldBeWasted(r.user)) {
    return messagePage("Keep your code", "Your subscription already covers you, so the code's days would be wasted. The code was not used: redeem it when your subscription has ended.", 409, { icon: "info", action: TO_PLAN });
  }
  if ((await redeem(env.DB, r.user.id, r.form.get("code"))) === null) {
    return messagePage("Not redeemed", "That code did not work: it may be mistyped, used or expired. After 10 wrong codes, wait 15 minutes.", 400);
  }
  return seeOther("/");
}

// POST /plan/subscribe: to PayPal's approval page. Nothing is stored until PayPal reports an approved subscription.
export async function subscribeAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  if (!salesOpen(env)) return messagePage("Not available", "Subscriptions are not on sale. You can get Pro with a code.", 404, { action: TO_PLAN });
  const plan = r.form.get("plan");
  if (!isPlan(plan)) return messagePage("Not subscribed", "Choose yearly or monthly.", 400, { action: TO_PLAN });
  if (liveSubscriptions(r.user).length) return messagePage("Already subscribed", "You have a subscription. To change it, cancel it first, then subscribe again.", 409, { icon: "info", action: TO_PLAN });
  if (isForLife(r.user)) return messagePage("Nothing to buy", "You have Pro for life.", 409, { icon: "info", action: TO_PLAN });
  if (!(await mayCallPayPal(env, r.user))) return messagePage("Too many tries", "Wait an hour, then try again. Nothing was charged.", 429, { action: TO_PLAN });
  const { origin } = new URL(request.url);
  try {
    return seeOther(
      await createSubscription(env, {
        planId: planId(env, plan),
        customId: r.user.id,
        brand: BRAND.name,
        returnUrl: `${origin}/plan/return`,
        cancelUrl: origin + PLAN_SECTION,
      }),
    );
  } catch (e) {
    return paypalDown(e, "PayPal is not answering", "Nothing was charged. Try again in a few minutes.");
  }
}

// GET /plan/return?subscription_id=...: back from PayPal. Only speeds things up; the webhook does the same.
export async function returnAction(request: Request, env: Env): Promise<Response> {
  const user = await sessionUser(env.DB, request);
  if (!user) return messagePage("Signed out", "Sign in to see your plan. If you approved a subscription on PayPal, it is added to your account by itself.", 401, { action: { href: PLAN_SECTION, label: "Sign in" } });
  const id = new URL(request.url).searchParams.get("subscription_id");
  if (!isSubscriptionId(id)) return messagePage("Not found", "This is not a PayPal subscription.", 400, { action: TO_PLAN });
  const wait = "Your plan updates by itself when PayPal confirms the subscription. This usually takes a few minutes; you can close this page.";
  if (!(await mayCallPayPal(env, user))) return messagePage("Almost done", wait, 200, { action: TO_PLAN });
  try {
    const synced = await syncSubscription(env, id, user.id);
    if (synced === null) return messagePage("Not found", "Your account has no such subscription.", 404, { action: TO_PLAN });
    if (synced === "pending") return messagePage("Almost done", wait, 200, { action: TO_PLAN });
  } catch (e) {
    return paypalDown(e, "Almost done", wait);
  }
  return seeOther(PLAN_SECTION);
}

// POST /plan/cancel
export async function cancelAction(request: Request, env: Env): Promise<Response> {
  const r = await signedInForm(request, env);
  if (r instanceof Response) return r;
  try {
    await cancelSubscriptions(env, r.user);
  } catch (e) {
    return paypalDown(e, "Not confirmed", "PayPal did not confirm the cancellation. Look at your plan in a few minutes; if it still renews, cancel again, or cancel it in your PayPal account.");
  }
  return seeOther(PLAN_SECTION);
}
