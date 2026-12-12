// Security headers of every page, asset and redirect. No inline styles or scripts anywhere, SVG included.
const CSP = [
  "default-src 'none'",
  "script-src 'self'",
  "style-src 'self'",
  "img-src 'self' data:",
  "connect-src 'self'",
  "base-uri 'none'",
  "frame-ancestors 'none'",
].join("; ");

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
