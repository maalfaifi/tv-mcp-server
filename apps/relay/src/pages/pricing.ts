// Pricing page: Free vs Pro.
import type { Env } from "../env";
import { FREE_CALLS_PER_DAY } from "../plans";
import { salesOpen } from "../subscriptions";
import { escapeHtml } from "../util";
import { BRAND, priceLabel, PRO_PRICE, YEARLY_SAVING } from "./brand";
import { page } from "./shell";

function planCard(name: string, price: string, callsPerDay: string, action: string, billing = ""): string {
  const facts = [
    ["Relay calls per day", callsPerDay],
    ["TVs and AI apps", "Unlimited"],
    ["LAN use (no relay)", "Unlimited"],
  ];
  return `<section class="card plan">
<h2>${name}</h2>
<p class="price">${escapeHtml(price)}</p>${billing}
<dl>${facts.map(([k, v]) => `<div><dt>${k}</dt><dd>${v}</dd></div>`).join("")}</dl>
${action}
</section>`;
}

export function pricingPage(_request: Request, env: Env): Response {
  const pro = salesOpen(env)
    ? planCard(
        "Pro",
        priceLabel("yearly"),
        "Unlimited",
        `<a class="btn" href="/#plan">Subscribe or redeem a code</a>`,
        `<p class="muted">Or ${priceLabel("monthly")}; yearly saves ${YEARLY_SAVING}%. US dollars, paid on PayPal. Renews until you cancel.</p>`,
      )
    : planCard("Pro", PRO_PRICE, "Unlimited", `<a class="btn" href="/#plan">Redeem a code</a>`);
  return page(
    "Pricing",
    `<div class="intro"><h1>Pricing</h1>
<p class="lead">The TV server is free. Plans cover use of the hosted relay.</p></div>
<div class="two plans">
${planCard("Free", "Free", String(FREE_CALLS_PER_DAY), `<a class="btn primary" href="/#start">Get started</a>`)}
${pro}
</div>`,
    {
      layout: "wide",
      at: "pricing",
      counted: true,
      description: `${BRAND.name} pricing: the TV server is free; plans cover use of the hosted relay.`,
    },
  );
}
