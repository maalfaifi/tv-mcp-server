import { createScheduledController } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { expect, it } from "vitest";
import worker from "../src/index";
import { FREE_CALLS_PER_DAY, takeCall } from "../src/plans";
import type { Subscription, User } from "../src/db";
import { createUser } from "./helpers";

const HOUR = 3600_000;

it("the daily clean-up deletes expired rows only and keeps a running calls counter", async () => {
  const user = await createUser(); // has a live session
  const t = Date.now();
  const insert = (sql: string, ...values: unknown[]) => env.DB.prepare(sql).bind(...values).run();
  await insert("INSERT INTO sessions (id_hash, user_id, created_at, expires_at) VALUES ('old', ?, 0, ?)", user.id, t - 1);
  for (const [id, expires] of [["old", t - 1], ["live", t + HOUR]] as const) {
    await insert("INSERT INTO pairings (device_code_hash, user_code, created_at, expires_at) VALUES (?, ?, 0, ?)", id, id, expires);
    await insert("INSERT INTO webauthn_challenges (id_hash, kind, challenge, expires_at) VALUES (?, 'login', 'c', ?)", id, expires);
  }
  const calls = `calls:${user.id}`;
  await insert("INSERT INTO rate_limits (key, window_start, count) VALUES ('old', ?, 1)", t - 24 * HOUR - 1);
  await insert("INSERT INTO rate_limits (key, window_start, count) VALUES (?, ?, ?)", calls, t - 23 * HOUR, FREE_CALLS_PER_DAY);

  await worker.scheduled(createScheduledController(), env);

  const column = async (sql: string) => (await env.DB.prepare(sql).raw()).flat();
  expect(await column("SELECT device_code_hash FROM pairings")).toEqual(["live"]);
  expect(await column("SELECT id_hash FROM webauthn_challenges")).toEqual(["live"]);
  expect(await column("SELECT COUNT(*) FROM sessions WHERE id_hash != 'old'")).toEqual([1]);
  expect(await column("SELECT COUNT(*) FROM sessions")).toEqual([1]);
  expect(await column("SELECT key FROM rate_limits")).toEqual([calls]);
  expect(await takeCall(env.DB, { id: user.id, pro_until: null, subscriptions: [] as Subscription[] } as User)).toBe(false); // still at the limit
});
