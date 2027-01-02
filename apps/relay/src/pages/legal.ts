// /privacy and /terms: short and factual, the published text.
// Keep the tables true: change them with every change to what the relay stores.
import { escapeHtml } from "../util";
import { BRAND, SALES } from "./brand";
import { page } from "./shell";

const NAME = escapeHtml(BRAND.name);
const updated = (date: string) => `<p class="muted">Last updated ${date}.</p>`;

const section = (title: string, body: string) => `<section><h2>${title}</h2>${body}</section>`;
const list = (items: string[]) => `<ul>${items.map((i) => `<li>${i}</li>`).join("")}</ul>`;

/** The owner's contact and refund rule, once decided (brand.ts). */
const contact = () => (SALES.supportEmail ? section("Contact", `<p>${escapeHtml(SALES.supportEmail)}</p>`) : "");
const refunds = () => (SALES.refundRule ? `<p>${escapeHtml(SALES.refundRule)}</p>` : "");

const privacy = () => `<h1>Privacy</h1>${updated("2 January 2027")}
${section(
  "Not stored",
  `<p>What goes through the relay: screen text, screenshots, text your AI types, links and results. It passes through memory to connect your AI app and your TV.</p>
<p>Your AI app receives it too, under its own provider's policy. Screens can show personal things, such as names and messages.</p>`,
)}
${section(
  "Stored",
  list([
    "<strong>Account:</strong> the name you enter, passkey public keys and sign-in sessions, until you delete the account. Sessions end after 30 days. We never get your fingerprint or face.",
    "<strong>TVs:</strong> name, model, app version and when it last connected, until you unlink the TV.",
    "<strong>AI apps:</strong> name, web address and connection date, until you disconnect the app or it goes unused for 90 days.",
    "<strong>Plan:</strong> when Pro ends and which codes you redeemed. A redeemed code stays counted after you delete your account, without your account on it.",
    "<strong>Subscription, if you buy one:</strong> PayPal's subscription id, plan, status and the date you paid until, until you delete the account. PayPal takes the payment; we never get your card or bank details.",
    "<strong>IR remotes, if you link a Tuya project:</strong> its Access ID, data center and Access Secret, the secret encrypted, until you unlink it or delete the account.",
    "<strong>Counters against abuse:</strong> by account or IP address, including your daily relay calls. They count for up to 24 hours; a daily clean-up then removes them.",
    "<strong>Service logs:</strong> web address requested, IP address, tool name, TV id, duration and result, for up to 7 days. Also the subscription id, if a payment arrives for a deleted account.",
    "<strong>Visits to the public pages:</strong> Cloudflare Web Analytics counts them, with page address, referring site, browser, country and loading times. It sets no cookies. It does not run on account, pairing or AI app approval pages.",
  ]),
)}
${section("Shared with", `<p>Cloudflare, which hosts the relay worldwide, and the AI apps you connect. PayPal, if you subscribe: it gets your account id with the order. Tuya, if you link an IR hub: the relay sends your IR commands to Tuya's cloud with your project's keys. Picture hosts, if your AI app shows a details card with a picture: TMDB, YouTube, Wikimedia, Amazon (IMDb), Apple Music or Spotify. The picture loads straight from the host, which can see your IP address. Authorities only when the law requires it. No ads, no selling data, no AI training on it.</p>`)}
${section("On the TV", `<p>The app reads the screen only when your AI asks, through Android's accessibility service. It keeps its access keys on the TV.</p>`)}
${section("Your control", `<p>Unlink TVs, disconnect AI apps or delete your account on the <a href="/">account page</a>. Deleting is immediate; copies in caches can last about a minute.</p>`)}
${contact()}`;

const terms = () => `<h1>Terms</h1>${updated("12 December 2026")}
<p>By using the ${NAME} app or relay, you agree to this.</p>
${section(
  "AI acts on your TV",
  list([
    "AI makes mistakes, and text on the screen can mislead it. You are responsible for what it does on your TV.",
    "Purchases, sign-outs and settings changes need an extra confirmation, but the AI gives it, not you, and some can be missed. Set purchase PINs in your TV's apps.",
    "Connect only AI apps you trust, and only TVs you own or may control.",
  ]),
)}
${section(
  "The TV app",
  list([
    "It is installed from this site, not from Google Play.",
    "The accessibility permission lets it read the screen and act in any app.",
    "Full control also turns on USB debugging (ADB). Leave it off unless you know what that allows.",
  ]),
)}
${section(
  "Fair use",
  `<p>Do not reach other people's TVs or accounts, attack or overload the relay, create accounts to get around limits, or break the law or the rules of the apps on your TV. Accounts that do may be closed.</p>`,
)}
${section(
  "Plans and codes",
  `<p>Free has a daily limit of relay calls, shown under <a href="/pricing">pricing</a>; calls that fail on the TV count. Pro has no daily limit. A code works once per account, has no cash value and may expire. Deleting your account ends your Pro.</p>`,
)}
${section(
  "Subscriptions",
  `<p>When Pro is sold by subscription, the price and billing period are shown before you pay, and PayPal takes the payment. It renews automatically every month or year until you cancel, on the account page or in PayPal. You then keep Pro until the end of the time you paid for. Deleting your account cancels the subscription.</p>${refunds()}`,
)}
${section(
  "No guarantee",
  `<p>This is an early service, provided as is. It can change, break or end. As far as the law allows, we are not liable for what an AI does on your TV, including purchases. Rights the law gives you stay yours.</p>`,
)}
${contact()}`;

export const privacyPage = () => page("Privacy", privacy(), { layout: "read", counted: true, description: `How ${BRAND.name} handles your data.` });
export const termsPage = () => page("Terms", terms(), { layout: "read", counted: true, description: `Terms of use for ${BRAND.name}.` });
