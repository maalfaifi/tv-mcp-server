// /.well-known/security.txt (RFC 9116): where to report a security problem.
import { CONTACT_EMAIL } from "./brand";
import { securityHeaders } from "./security";

/** Expires is required, under a year advised. Counted from the request, so it never lapses while the site is up. */
const VALID_DAYS = 180;

export function securityTxt(request: Request): Response {
  const expires = new Date(Date.now() + VALID_DAYS * 86_400_000).toISOString().slice(0, 10);
  const lines = [
    `Contact: mailto:${CONTACT_EMAIL}`,
    `Expires: ${expires}T00:00:00Z`,
    "Preferred-Languages: en, ar",
    `Canonical: ${new URL(request.url).origin}/.well-known/security.txt`,
  ];
  const headers = securityHeaders(new Headers());
  headers.set("Content-Type", "text/plain; charset=utf-8");
  headers.set("Cache-Control", "public, max-age=86400");
  return new Response(lines.join("\n") + "\n", { headers });
}
