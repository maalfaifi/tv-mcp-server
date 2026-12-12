// Pricing page: Free vs Pro, redeem behind REDEEM_ENABLED.
import { escapeHtml } from "../util";
import { PRO_PRICE, REDEEM_ENABLED } from "./brand";
import { page } from "./layout";

export function pricingPage(): Response {
  const redeem = REDEEM_ENABLED
    ? `<form method="post" action="/redeem"><label for="code">Code</label><input id="code" name="code" autocomplete="off"><button type="submit" class="primary">Redeem</button></form>`
    : `<p class="muted">Redeeming codes is coming soon.</p><button type="button" disabled>Redeem</button>`;
  return page(
    "Pricing",
    `<h1>Pricing</h1>
<p>The TV server is free. Plans cover use of the hosted relay.</p>
<table class="plans">
<caption class="muted">Limits are being finalized.</caption>
<thead><tr><th scope="col"></th><th scope="col">Free</th><th scope="col">Pro</th></tr></thead>
<tbody>
<tr><th scope="row">Price</th><td>Free</td><td>${escapeHtml(PRO_PRICE)}</td></tr>
<tr><th scope="row">TVs</th><td>1</td><td>More</td></tr>
<tr><th scope="row">LAN use (no relay)</th><td>Unlimited</td><td>Unlimited</td></tr>
</tbody></table>
<section class="card"><h2>Have a code?</h2>${redeem}</section>`,
  );
}
