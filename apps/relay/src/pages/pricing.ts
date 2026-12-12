// Pricing page: Free vs Pro.
import { FREE_CALLS_PER_DAY } from "../plans";
import { escapeHtml } from "../util";
import { PRO_PRICE } from "./brand";
import { page } from "./shell";

function planCard(name: string, price: string, callsPerDay: string, action: string): string {
  const facts = [
    ["Relay calls per day", callsPerDay],
    ["TVs and AI apps", "Unlimited"],
    ["LAN use (no relay)", "Unlimited"],
  ];
  return `<section class="card plan">
<h2>${name}</h2>
<p class="price">${escapeHtml(price)}</p>
<dl>${facts.map(([k, v]) => `<div><dt>${k}</dt><dd>${v}</dd></div>`).join("")}</dl>
${action}
</section>`;
}

export function pricingPage(): Response {
  return page(
    "Pricing",
    `<div class="intro"><h1>Pricing</h1>
<p class="lead">The TV server is free. Plans cover use of the hosted relay.</p></div>
<div class="two plans">
${planCard("Free", "Free", String(FREE_CALLS_PER_DAY), `<a class="btn primary" href="/#start">Get started</a>`)}
${planCard("Pro", PRO_PRICE, "Unlimited", `<a class="btn" href="/#plan">Redeem a code</a>`)}
</div>`,
    { layout: "wide", at: "pricing" },
  );
}
