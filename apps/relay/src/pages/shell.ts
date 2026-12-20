// The frame around every page: head, top bar, footer. Also the one-message page.
import { escapeHtml } from "../util";
import { SCRIPT_URL, STYLES_URL } from "./assets";
import { BRAND } from "./brand";
import { FAVICON, icon, MARK, type IconName } from "./icons";
import { allowVisitCounting, securityHeaders } from "./security";

const NAME = escapeHtml(BRAND.name);
/** Start the stylesheet and script while the page is still arriving; Cloudflare also sends it as a 103 Early Hint. */
const PRELOAD = `<${STYLES_URL}>; rel=preload; as=style, <${SCRIPT_URL}>; rel=preload; as=script`;

interface PageInit {
  status?: number;
  headers?: HeadersInit;
  /** `focus` (default): one narrow column for one task. `read`: long text. `wide`: landing, pricing, account. */
  layout?: "focus" | "read" | "wide";
  /** Where the visitor is, for the top bar. The landing page is the account's signed-out state. */
  at?: "landing" | "pricing" | "account";
  /** A public page, whose visits Cloudflare may count. Default: no. */
  counted?: boolean;
  /** One sentence for search results. Default: the brand description. */
  description?: string;
}

function topBar(at: PageInit["at"]): string {
  const here = (p: PageInit["at"]) => (p === at ? ' aria-current="page"' : "");
  const account = at === "landing" ? `<a class="btn" href="/#plan">Sign in</a>` : `<a class="btn" href="/"${here("account")}>Account</a>`;
  return `<header class="bar">
<a class="brand" href="/" aria-label="${NAME} home">${MARK}<span>${NAME}</span></a>
<nav aria-label="Site"><a class="setup-link" href="/#start">Set up</a><a href="/pricing"${here("pricing")}>Pricing</a>${account}</nav>
</header>`;
}

export function page(title: string, body: string, { status = 200, headers: extra, layout = "focus", at, counted = false, description = BRAND.description }: PageInit = {}): Response {
  const headers = securityHeaders(new Headers(extra));
  if (counted) allowVisitCounting(headers);
  headers.set("Content-Type", "text/html; charset=utf-8");
  headers.set("Link", PRELOAD);
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)} · ${NAME}</title>
<meta name="description" content="${escapeHtml(description)}">
<link rel="icon" href="${FAVICON}">
<link rel="stylesheet" href="${STYLES_URL}">
<script src="${SCRIPT_URL}" defer></script>
</head>
<body>
${topBar(at)}
<main class="${layout}">
${body}
<p id="status" role="status" aria-live="polite"></p>
</main>
<footer><span>${NAME}</span><nav aria-label="More"><a href="/privacy">Privacy</a><a href="/terms">Terms</a><a href="${BRAND.releases}">APK</a><a href="${BRAND.source}">GitHub</a></nav></footer>
</body>
</html>`;
  return new Response(html, { status, headers });
}

interface MessageInit {
  headers?: HeadersInit;
  /** Default: an alert for error statuses, else neutral. */
  icon?: IconName;
  /** The one thing to do next. */
  action?: { href: string; label: string };
}

export function messagePage(title: string, message: string, status = 200, init: MessageInit = {}): Response {
  const { headers, icon: name = status >= 400 ? "alert" : "info", action = { href: "/", label: `Back to ${BRAND.name}` } } = init;
  return page(
    title,
    `<section class="card message">
<span class="badge${status >= 400 ? " bad" : ""}">${icon(name)}</span>
<h1>${escapeHtml(title)}</h1>
<p>${escapeHtml(message)}</p>
<a class="btn primary" href="${escapeHtml(action.href)}">${escapeHtml(action.label)}</a>
</section>`,
    { status, headers },
  );
}
