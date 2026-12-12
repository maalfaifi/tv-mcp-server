// Pricing page: Free vs Pro.
import { FREE_CALLS_PER_DAY } from "../plans";
import { escapeHtml } from "../util";
import { PRO_PRICE } from "./brand";
import { page } from "./layout";

export function pricingPage(): Response {
  return page(
    "Pricing",
    `<h1>Pricing</h1>
<p>The TV server is free. Plans cover use of the hosted relay.</p>
<table class="plans">
<thead><tr><th scope="col"></th><th scope="col">Free</th><th scope="col">Pro</th></tr></thead>
<tbody>
<tr><th scope="row">Price</th><td>Free</td><td>${escapeHtml(PRO_PRICE)}</td></tr>
<tr><th scope="row">Relay calls per day</th><td>${FREE_CALLS_PER_DAY}</td><td>Unlimited</td></tr>
<tr><th scope="row">TVs and AI apps</th><td>Unlimited</td><td>Unlimited</td></tr>
<tr><th scope="row">LAN use (no relay)</th><td>Unlimited</td><td>Unlimited</td></tr>
</tbody></table>
<section class="card"><h2>Have a code?</h2><p><a href="/#plan">Redeem it on your account page</a></p></section>`,
  );
}
