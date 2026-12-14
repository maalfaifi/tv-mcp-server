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
  js: { body: SCRIPT, type: "text/javascript; charset=utf-8" },
  css: { body: STYLES, type: "text/css; charset=utf-8" },
};

/** `?v=` changes with the content, so new HTML never meets an old cached file. */
export const SCRIPT_URL = `/app.js?v=${version(SCRIPT)}`;
export const STYLES_URL = `/app.css?v=${version(STYLES)}`;

export function asset(kind: keyof typeof ASSETS): Response {
  const headers = securityHeaders(new Headers());
  headers.set("Content-Type", ASSETS[kind].type);
  // Short on purpose: the server ignores `v`, so mid-deploy an old Worker may answer a new URL.
  headers.set("Cache-Control", "public, max-age=300");
  return new Response(ASSETS[kind].body, { headers });
}
