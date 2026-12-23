// Copies the built TV server APK into public/ so `wrangler deploy` serves it at /apk, and writes its version beside it.
// Build it first: TVMCP_RELAY_URL=https://<relay> apps/androidtv-mcp-server/build.sh
import { execFileSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const relay = join(dirname(fileURLToPath(import.meta.url)), "..");
const src = join(relay, "../androidtv-mcp-server/build/androidtv-mcp-server.apk");
const dst = join(relay, "public/androidtv-mcp-server.apk");
if (!existsSync(src)) {
  console.warn(`copy-apk: ${src} missing; deploying without /apk (or with the APK already in public/).`);
} else {
  // From the APK itself, not protocol/VERSION: TVs offer an update to this version, so it must be the one they get.
  const version = JSON.parse(execFileSync("unzip", ["-p", src, "assets/tools.json"], { encoding: "utf-8" })).contract_version;
  if (!/^\d+\.\d+\.\d+$/.test(version)) throw new Error(`copy-apk: no version in ${src}`);
  mkdirSync(dirname(dst), { recursive: true });
  copyFileSync(src, dst);
  writeFileSync(join(relay, "public/androidtv-mcp-server.version"), `${version}\n`);
  console.log(`copy-apk: ${src} (${version}) -> ${dst}`);
}
