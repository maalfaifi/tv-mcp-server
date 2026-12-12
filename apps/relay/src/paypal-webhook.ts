// POST /paypal/webhook: PayPal says a subscription changed. The message only names the subscription to look up.
import type { Env } from "./env";
import { isSubscriptionId, paypalConfigured, PayPalError, webhookVerified } from "./paypal";
import { syncSubscription } from "./subscriptions";
import { jsonError } from "./util";

const MAX_BODY = 64 * 1024;

/** The subscription an event is about, or null for events we do not use. */
function subscriptionIdOf(event: any): string | null {
  const type = String(event?.event_type ?? "");
  const id = type.startsWith("BILLING.SUBSCRIPTION.") ? event.resource?.id : type === "PAYMENT.SALE.COMPLETED" ? event.resource?.billing_agreement_id : null;
  return isSubscriptionId(id) ? id : null;
}

/** 2xx = done; PayPal sends anything else again, for up to 3 days. */
export async function paypalWebhook(request: Request, env: Env): Promise<Response> {
  if (!paypalConfigured(env) || !env.PAYPAL_WEBHOOK_ID) return jsonError(404, "not_found");
  if (Number(request.headers.get("Content-Length") ?? "0") > MAX_BODY) return jsonError(413, "too_large");
  const bytes = await request.arrayBuffer();
  if (bytes.byteLength > MAX_BODY) return jsonError(413, "too_large");
  let text: string;
  let event: unknown;
  try {
    text = new TextDecoder("utf-8", { fatal: true, ignoreBOM: true }).decode(bytes);
    event = JSON.parse(text);
  } catch {
    return jsonError(400, "bad_request");
  }
  try {
    if (!(await webhookVerified(env, request.headers, text))) return jsonError(400, "not_verified");
    const id = subscriptionIdOf(event);
    if (id) await syncSubscription(env, id);
  } catch (e) {
    if (!(e instanceof PayPalError)) throw e;
    console.error(e.message);
    return jsonError(503, "paypal_unavailable");
  }
  return new Response(null, { status: 200 });
}
