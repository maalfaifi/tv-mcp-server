// tvmcp relay Worker (A25): routes the TV endpoints (protocol/relay.md), the account/pairing/consent pages and,
// through the OAuth provider, `/mcp`.
import { deleteExpired } from "./cleanup";
import type { Env } from "./env";
import { oauthProvider } from "./oauth";
import { accountPage, deleteAccountAction, disconnectAction, removePasskeyAction, renameAction, signOutAction, signOutEverywhereAction, unpairAction } from "./pages/account";
import { authorizeAction, authorizePage } from "./pages/authorize";
import { apkDownload } from "./apk";
import { asset } from "./pages/assets";
import { irLinkAction, irUnlinkAction } from "./pages/ir";
import { privacyPage, termsPage } from "./pages/legal";
import { cancelAction, redeemAction, returnAction, subscribeAction } from "./pages/plan";
import { pricingPage } from "./pages/pricing";
import { pairAction, pairPage } from "./pages/pair";
import { securityTxt } from "./pages/security-txt";
import { messagePage } from "./pages/shell";
import { tvConnect, tvInit, tvToken, tvUnpair } from "./pairing";
import { paypalWebhook } from "./paypal-webhook";
import { addPasskeyOptions, addPasskeyVerify, loginOptions, loginVerify, signupOptions, signupVerify } from "./passkeys";
import { sameOrigin } from "./sessions";
import { syncOverdue } from "./subscriptions";
import { jsonError } from "./util";

export { TvLink } from "./tvlink";

type Handler = (request: Request, env: Env) => Promise<Response> | Response;

const routes: Record<string, Partial<Record<"GET" | "HEAD" | "POST", Handler>>> = {
  "/": { GET: accountPage },
  "/app.js": { GET: (request) => asset("js", request) },
  "/app.css": { GET: (request) => asset("css", request) },
  "/pricing": { GET: pricingPage },
  "/privacy": { GET: privacyPage },
  "/terms": { GET: termsPage },
  "/.well-known/security.txt": { GET: securityTxt, HEAD: securityTxt },
  "/pair": { GET: pairPage, POST: pairAction },
  "/authorize": { GET: authorizePage, POST: authorizeAction },
  "/tvs/rename": { POST: renameAction },
  "/tvs/unpair": { POST: unpairAction },
  "/apps/disconnect": { POST: disconnectAction },
  "/plan/redeem": { POST: redeemAction },
  "/plan/subscribe": { POST: subscribeAction },
  "/plan/return": { GET: returnAction },
  "/plan/cancel": { POST: cancelAction },
  "/ir/link": { POST: irLinkAction },
  "/ir/unlink": { POST: irUnlinkAction },
  "/paypal/webhook": { POST: paypalWebhook },
  "/signout": { POST: signOutAction },
  "/signout/everywhere": { POST: signOutEverywhereAction },
  "/account/delete": { POST: deleteAccountAction },
  "/passkeys/remove": { POST: removePasskeyAction },
  "/tv/init": { POST: tvInit },
  "/tv/token": { POST: tvToken },
  "/tv/unpair": { POST: tvUnpair },
  "/tv/connect": { GET: tvConnect },
  "/apk": { GET: apkDownload, HEAD: apkDownload },
  "/apk/": { GET: apkDownload, HEAD: apkDownload },
  "/askremote.apk": { GET: apkDownload, HEAD: apkDownload },
};

// JSON endpoints called by the pages' script: same-origin only (CSRF).
const authRoutes: Record<string, Handler> = {
  "/auth/signup/options": signupOptions,
  "/auth/signup/verify": signupVerify,
  "/auth/login/options": loginOptions,
  "/auth/login/verify": loginVerify,
  "/auth/passkeys/options": addPasskeyOptions,
  "/auth/passkeys/verify": addPasskeyVerify,
};

export const app: ExportedHandler<Env> = {
  async fetch(request, env) {
    const { pathname } = new URL(request.url);
    const auth = authRoutes[pathname];
    if (auth) {
      if (request.method !== "POST") return jsonError(405, "method_not_allowed");
      if (!sameOrigin(request)) return jsonError(403, "bad_origin", "Cross-site request refused.");
      return auth(request, env);
    }
    const route = routes[pathname];
    if (!route) return messagePage("Not found", "There is nothing here.", 404);
    const handler = route[request.method as "GET" | "HEAD" | "POST"];
    if (!handler) return new Response("Method not allowed", { status: 405, headers: { Allow: Object.keys(route).join(", ") } });
    return handler(request, env);
  },
};

export default {
  fetch(request, env, ctx) {
    const url = new URL(request.url);
    // OAuth metadata needs an https origin; plain-http requests (scanners, typed URLs) are sent to https.
    if (url.protocol === "http:" && url.hostname !== "localhost" && url.hostname !== "127.0.0.1") {
      url.protocol = "https:";
      return Response.redirect(url.toString(), 301);
    }
    return oauthProvider(url.origin, app).fetch(request, env, ctx);
  },
  async scheduled(_controller, env) {
    await deleteExpired(env.DB);
    await syncOverdue(env);
  },
} satisfies ExportedHandler<Env>;
