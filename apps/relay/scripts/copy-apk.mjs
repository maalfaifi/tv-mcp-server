// Copies the built TV server APK into public/ so `wrangler deploy` serves it at /apk.
// Build it first: TVMCP_RELAY_URL=https://<relay> apps/androidtv-mcp-server/build.sh
import { copyFileSync, existsSync, mkdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const relay = join(dirname(fileURLToPath(import.meta.url)), "..");
const src = join(relay, "../androidtv-mcp-server/build/androidtv-mcp-server.apk");
const dst = join(relay, "public/androidtv-mcp-server.apk");
if (!existsSync(src)) {
  console.warn(`copy-apk: ${src} missing; deploying without /apk (or with the APK already in public/).`);
} else {
  mkdirSync(dirname(dst), { recursive: true });
  copyFileSync(src, dst);
  console.log(`copy-apk: ${src} -> ${dst}`);
}
