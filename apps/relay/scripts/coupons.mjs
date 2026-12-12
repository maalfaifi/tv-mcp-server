#!/usr/bin/env node
// Owner tool for Pro plans: mint, list and revoke coupons, list users, grant Pro. Talks to D1 through
// `wrangler d1 execute`; nothing here is reachable from the web. Design: docs/architecture/subscriptions-proposal.md.
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";
import { couponCodeHash, newCouponCode } from "../src/coupon-code.ts";
import { randomToken } from "../src/util.ts";

const USAGE = `Usage: node scripts/coupons.mjs <command> --local|--remote

  mint --days N|lifetime [--uses 1] [--count 1] [--redeem-by YYYY-MM-DD] [--label text]
  list
  revoke <coupon id>
  users
  grant <user id> <days|lifetime>

--redeem-by: the last day (UTC) the code works. A grant adds days after the current Pro end, like a coupon.`;

const DATABASE = "tvmcp-relay";
const DAY_MS = 86_400_000;
const LIFETIME_DAYS = 36_500; // 100 years

class UsageError extends Error {}

// ---- Input checks: every value below reaches SQL only as a checked integer, a checked id or through text(). ----

function integer(raw, name, max) {
  const n = /^\d{1,9}$/.test(raw ?? "") ? Number(raw) : 0;
  if (n < 1 || n > max) throw new UsageError(`${name} must be a whole number from 1 to ${max}.`);
  return n;
}

const days = (raw) => (raw === "lifetime" ? LIFETIME_DAYS : integer(raw, "days", LIFETIME_DAYS));

function id(raw, prefix) {
  if (!new RegExp(`^${prefix}_[A-Za-z0-9_-]{1,64}$`).test(raw ?? "")) throw new UsageError(`Expected an id like ${prefix}_...`);
  return `'${raw}'`;
}

function text(raw) {
  if (raw === undefined) return "NULL";
  if (!raw || raw.length > 100 || /\p{Cc}/u.test(raw)) throw new UsageError("label must be 1 to 100 printable characters.");
  return `'${raw.replaceAll("'", "''")}'`;
}

function endOfDay(raw) {
  if (raw === undefined) return "NULL";
  const t = /^\d{4}-\d{2}-\d{2}$/.test(raw) ? Date.parse(`${raw}T23:59:59.999Z`) : NaN;
  // The round trip refuses dates such as 2027-02-31.
  if (Number.isNaN(t) || new Date(t).toISOString().slice(0, 10) !== raw) throw new UsageError("redeem-by must be a date, YYYY-MM-DD.");
  if (t <= Date.now()) throw new UsageError("redeem-by is in the past.");
  return t;
}

// ---- Commands: arguments → SQL. Exported for the tests, which run the SQL on D1. ----

/** New codes and the INSERT that stores their hashes. */
export async function mint(opts) {
  const row = [text(opts.label), days(opts.days), integer(opts.uses ?? "1", "uses", 1_000_000), endOfDay(opts["redeem-by"]), Date.now()].join(", ");
  const codes = Array.from({ length: integer(opts.count ?? "1", "count", 100) }, newCouponCode);
  const rows = await Promise.all(codes.map(async (c) => `('cpn_${randomToken(12)}', '${await couponCodeHash(c)}', ${row})`));
  return {
    codes,
    sql: `INSERT INTO coupons (id, code_hash, label, days, max_uses, redeem_by, created_at) VALUES ${rows.join(", ")}`,
  };
}

export const revokeSql = (couponId) =>
  `UPDATE coupons SET revoked_at = ${Date.now()} WHERE id = ${id(couponId, "cpn")} AND revoked_at IS NULL RETURNING id, label`;

export const grantSql = (userId, amount) =>
  `UPDATE users SET pro_until = MAX(COALESCE(pro_until, 0), ${Date.now()}) + ${days(amount) * DAY_MS} WHERE id = ${id(userId, "usr")} RETURNING id, name, pro_until`;

const LIST_SQL = `SELECT c.id, c.label, c.days, (SELECT COUNT(*) FROM coupon_redemptions r WHERE r.coupon_id = c.id) AS used,
  c.max_uses, c.redeem_by, c.revoked_at, c.created_at FROM coupons c ORDER BY c.created_at`;
const USERS_SQL = "SELECT id, name, created_at, pro_until FROM users ORDER BY created_at";

// ---- Running it ----

const WRANGLER = fileURLToPath(new URL("../node_modules/wrangler/bin/wrangler.js", import.meta.url));

/** Runs one statement through wrangler and returns its rows. Not `npx`: it would put the SQL through a shell. */
function execute(target, sql) {
  const r = spawnSync(process.execPath, [WRANGLER, "d1", "execute", DATABASE, target, "--json", `--command=${sql}`], {
    cwd: new URL("..", import.meta.url),
    encoding: "utf8",
    stdio: ["inherit", "pipe", "inherit"],
  });
  if (r.error) throw r.error;
  if (r.status !== 0) throw new Error(`wrangler failed:\n${r.stdout}`);
  return JSON.parse(r.stdout)[0].results;
}

/** console.table escapes control characters, so a user's name cannot play tricks on the terminal. */
function show(rows) {
  if (!rows.length) return console.log("None.");
  const date = (t) => t && new Date(t).toISOString().slice(0, 10);
  const dates = ["created_at", "redeem_by", "revoked_at", "pro_until"];
  console.table(rows.map((row) => Object.fromEntries(Object.entries(row).map(([k, v]) => [k, dates.includes(k) ? date(v) : v]))));
}

function showChanged(rows, missing) {
  if (!rows.length) throw new Error(missing);
  show(rows);
}

async function main(argv) {
  const string = { type: "string" };
  const boolean = { type: "boolean" };
  const { values, positionals } = parseArgs({
    args: argv,
    allowPositionals: true,
    options: { local: boolean, remote: boolean, days: string, uses: string, count: string, "redeem-by": string, label: string },
  });
  const { local, remote, ...opts } = values;
  const [command, ...args] = positionals;
  const arity = { mint: 0, list: 0, revoke: 1, users: 0, grant: 2 }[command];
  if (arity === undefined || args.length !== arity) throw new UsageError("Unknown command or wrong number of arguments.");
  if (!!local === !!remote) throw new UsageError("Pass exactly one of --local and --remote.");
  if (command !== "mint" && Object.keys(opts).length) throw new UsageError(`${command} takes no options.`);
  const run = (sql) => execute(local ? "--local" : "--remote", sql);

  switch (command) {
    case "mint": {
      const { codes, sql } = await mint(opts);
      run(sql);
      console.log(codes.join("\n"));
      console.error("Stored hashed: these codes cannot be shown again.");
      break;
    }
    case "list":
      return show(run(LIST_SQL));
    case "revoke":
      return showChanged(run(revokeSql(args[0])), "No such coupon, or it is already revoked.");
    case "users":
      return show(run(USERS_SQL));
    case "grant":
      return showChanged(run(grantSql(...args)), "No such user.");
  }
}

if (import.meta.main) {
  main(process.argv.slice(2)).catch((e) => {
    const usage = e instanceof UsageError || e.code?.startsWith("ERR_PARSE_ARGS");
    console.error(usage ? `${e.message}\n\n${USAGE}` : e.message);
    process.exitCode = 1;
  });
}
