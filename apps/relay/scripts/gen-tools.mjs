// Regenerate src/generated/tools.json from protocol/bundle.py (the TV contract's tools/list + guide).
// The file is committed so builds need no python; `--check` fails if it is out of date.
import { execFileSync } from "node:child_process";
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const bundlePy = join(here, "../../../protocol/bundle.py");
const out = join(here, "../src/generated/tools.json");

const fresh = execFileSync("python3", [bundlePy], { encoding: "utf-8" });
if (process.argv.includes("--check")) {
  let current = "";
  try { current = readFileSync(out, "utf-8"); } catch {}
  if (current !== fresh) {
    console.error("src/generated/tools.json is out of date: run `npm run gen`");
    process.exit(1);
  }
  console.log("src/generated/tools.json is up to date");
} else {
  writeFileSync(out, fresh);
  console.log("wrote src/generated/tools.json");
}
