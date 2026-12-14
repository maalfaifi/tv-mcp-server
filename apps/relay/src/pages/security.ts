// Security headers of every page, asset and redirect. No inline styles or scripts anywhere, SVG included.
const csp = (scripts: string) => [
  "default-src 'none'",
  `script-src ${scripts}`,
  "style-src 'self'",
  "img-src 'self' data:",
  "connect-src 'self'",
  "base-uri 'none'",
  "frame-ancestors 'none'",
].join("; ");

const CSP = csp("'self'");
/** Cloudflare Web Analytics: Cloudflare adds its script to every page, this lets it run. It reports to our own /cdn-cgi/rum. */
const COUNTED_CSP = csp("'self' https://static.cloudflareinsights.com");

/** For public pages only: the script reports page addresses, and /pair's can hold a code. */
export function allowVisitCounting(h: Headers): void {
  h.set("Content-Security-Policy", COUNTED_CSP);
}

export function securityHeaders(h: Headers): Headers {
  h.set("Content-Security-Policy", CSP);
  h.set("X-Frame-Options", "DENY");
  // same-origin, not no-referrer: with no-referrer, Safari sends `Origin: null` on form POSTs (breaks sameOrigin).
  h.set("Referrer-Policy", "same-origin");
  h.set("X-Content-Type-Options", "nosniff");
  h.set("Strict-Transport-Security", "max-age=31536000");
  h.set("Cache-Control", "no-store");
  return h;
}
