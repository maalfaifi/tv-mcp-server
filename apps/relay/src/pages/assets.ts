// The static assets (/app.js, /app.css) and their versioned URLs.
import { HERO_SCRIPT } from "./hero";
import { SCRIPT as PAGE_SCRIPT } from "./script";
import { securityHeaders } from "./security";
import { STYLES } from "./styles";

const SCRIPT = PAGE_SCRIPT + HERO_SCRIPT;

/** FNV-1a: a short content version (not security). */
function version(text: string): string {
  let h = 0x811c9dc5;
  for (let i = 0; i < text.length; i++) h = Math.imul(h ^ text.charCodeAt(i), 0x01000193);
  return (h >>> 0).toString(16);
}

const ASSETS = {
  js: { body: SCRIPT, type: "text/javascript; charset=utf-8", version: version(SCRIPT) },
  css: { body: STYLES, type: "text/css; charset=utf-8", version: version(STYLES) },
};

/** `?v=` changes with the content, so new HTML never meets an old cached file. */
export const SCRIPT_URL = `/app.js?v=${ASSETS.js.version}`;
export const STYLES_URL = `/app.css?v=${ASSETS.css.version}`;

/** A year, never revalidated: the URL names exactly these bytes. */
const LONG = "public, max-age=31536000, immutable";
/** Mid-deploy an old Worker may answer a new `v`, or a new one an old `v`: never keep those long. */
const SHORT = "public, max-age=300";

export function asset(kind: keyof typeof ASSETS, request: Request): Response {
  const { body, type, version: current } = ASSETS[kind];
  const headers = securityHeaders(new Headers());
  headers.set("Content-Type", type);
  headers.set("Cache-Control", new URL(request.url).searchParams.get("v") === current ? LONG : SHORT);
  return new Response(body, { headers });
}
