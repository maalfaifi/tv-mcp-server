// The relay's IR tools (A26): a TV, set-top box or air conditioner through the user's Tuya (Smart Life) IR hub. The
// relay calls Tuya's cloud itself, so they work while the TV is off or has no app. Tools are listed only to accounts
// that linked a Tuya project (tuya-link.ts); Tuya's API: tuya.ts.
import type { Env } from "./env";
import { toolError, type Json } from "./tool-result";
import {
  acStatus,
  learnedCodes,
  listHubs,
  listRemotes,
  OFFLINE_CODE,
  PERMISSION_CODE,
  remoteKeys,
  sendAc,
  sendKey,
  sendLearnedCode,
  TuyaError,
  type TuyaKeyList,
  type TuyaKeys,
} from "./tuya";
import { tuyaKeys } from "./tuya-link";

const REMOTE_PROPERTY = {
  type: "string",
  description: "Remote name from ir_remotes. Omit when there is only one remote of the kind the tool needs.",
  maxLength: 60,
};

export const IR_TOOLS: Json[] = [
  {
    name: "ir_remotes",
    title: "List IR remotes",
    description:
      "Lists the infrared remotes of the user's Smart Life (Tuya) IR hub: each remote's name to pass as `remote`, what it controls (TV, set-top box, air conditioner...) and its keys. IR tools work even when the TV is off: use them for the TV's power, for a satellite or cable receiver, and for the air conditioner. Call it first.",
    inputSchema: { type: "object", properties: {}, additionalProperties: false },
    annotations: { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: true },
  },
  {
    name: "ir_send",
    title: "Press an IR remote key",
    description:
      "Presses one key of an IR remote through the hub, like the real remote: power, volume_up, volume_down, channel_up, channel_down, mute, ok, up, down, left, right, back, home, menu, input, a digit, or any key name from ir_remotes. The hub cannot see the device: the result only says the signal was sent, so check with tv_snapshot or ask the user when it matters. Power keys usually toggle. For an air conditioner use ir_ac; for a channel number use ir_channel.",
    inputSchema: {
      type: "object",
      properties: {
        remote: REMOTE_PROPERTY,
        key: { type: "string", description: "Key name, e.g. volume_up.", minLength: 1, maxLength: 40 },
        times: { type: "integer", description: "Presses, one after another (default 1).", minimum: 1, maximum: 10 },
      },
      required: ["key"],
      additionalProperties: false,
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: true },
  },
  {
    name: "ir_channel",
    title: "Go to a channel number",
    description:
      "Types a channel number digit by digit on an IR remote, as a person would on the real remote. Without `remote` it uses the only set-top box, else the only TV.",
    inputSchema: {
      type: "object",
      properties: {
        remote: REMOTE_PROPERTY,
        number: { type: "string", description: "The channel number, e.g. \"101\".", pattern: "^[0-9]{1,5}$" },
      },
      required: ["number"],
      additionalProperties: false,
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: true },
  },
  {
    name: "ir_ac",
    title: "Set the air conditioner",
    description:
      "Sends a whole air conditioner state through the IR hub: power, and when on, mode, temperature and fan speed (omitted ones keep what the hub sent last, shown by ir_remotes). The hub cannot read the unit: the state it reports is what it sent last. Without `remote` it uses the only air conditioner.",
    inputSchema: {
      type: "object",
      properties: {
        remote: REMOTE_PROPERTY,
        power: { type: "string", enum: ["on", "off"] },
        mode: { type: "string", enum: ["cool", "heat", "auto", "fan", "dry"] },
        temp: { type: "integer", description: "Degrees Celsius.", minimum: 16, maximum: 31 },
        fan: { type: "string", enum: ["auto", "low", "medium", "high"] },
      },
      required: ["power"],
      additionalProperties: false,
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: true },
  },
];

export const IR_TOOL_NAMES = new Set(IR_TOOLS.map((t) => t.name as string));

/** IR tools that send something: they count against the Free plan's daily calls, like TV tools. */
export const IR_SENDING = new Set(["ir_send", "ir_channel", "ir_ac"]);

/** Tuya's IR categories (`GET /v2.0/infrareds/{id}/categories`). */
const KINDS: Record<number, string> = {
  1: "set-top box",
  2: "TV",
  3: "TV box",
  4: "DVD",
  5: "air conditioner",
  6: "projector",
  7: "audio",
  8: "fan",
  9: "camera",
  10: "light",
  11: "purifier",
  12: "heater",
  999: "DIY",
};
const SET_TOP_BOX = 1;
const TV = 2;
const AIR_CONDITIONER = 5;
/** Tuya's brand id for a remote the hub learned key by key. */
const LEARNED_BRAND = 999999;

/** Our names for Tuya's key ids (the same ids in its code library and in learned codes). */
const KEY_NAMES: Record<number, string> = {
  1: "power",
  42: "ok",
  43: "channel_up",
  44: "channel_down",
  45: "menu",
  46: "up",
  47: "down",
  48: "left",
  49: "right",
  50: "volume_up",
  51: "volume_down",
  56: "0",
  61: "1",
  66: "2",
  71: "3",
  76: "4",
  81: "5",
  86: "6",
  91: "7",
  96: "8",
  101: "9",
  106: "mute",
  111: "input",
  116: "back",
  136: "home",
};

/** Other words for the same key, after norm(). */
const SYNONYMS: Record<string, string> = {
  onoff: "power",
  enter: "ok",
  select: "ok",
  confirm: "ok",
  return: "back",
  source: "input",
  volup: "volumeup",
  voldown: "volumedown",
  chup: "channelup",
  chdown: "channeldown",
};

/** `Volume+`, `volume_up` and `Volume Up` all become `volumeup`. */
export function norm(s: string): string {
  return s
    .toLowerCase()
    .trim()
    .replace(/\+$/, "up")
    .replace(/-$/, "down")
    .replace(/[^\p{L}\p{N}]+/gu, "");
}

const MODES = ["cool", "heat", "auto", "fan", "dry"] as const;
const FANS = ["auto", "low", "medium", "high"] as const;

interface Remote {
  hubId: string;
  hubName: string;
  hubOnline: boolean;
  id: string;
  name: string;
  category: number;
  brand: string | null;
  index: number | null;
  learned: boolean;
}

interface RemoteKey {
  name: string;
  keyId: number;
  key: string;
  label: string;
  code?: string;
}

interface AcRange {
  modes: string[];
  temps: number[];
  fans: string[];
}

interface Detail {
  keys: RemoteKey[];
  ac?: AcRange;
}

const CACHE_MS = 10 * 60_000;
/** Remotes and keys by user, kept by this isolate for a while: listing them takes several Tuya calls. */
const remoteCache = new Map<string, { at: number; remotes: Remote[] }>();
const detailCache = new Map<string, { at: number; detail: Detail }>();

/** After the user links, replaces or unlinks a project. */
export function forgetIrCache(userId: string): void {
  remoteCache.delete(userId);
  for (const k of detailCache.keys()) if (k.startsWith(`${userId}:`)) detailCache.delete(k);
}

async function loadRemotes(keys: TuyaKeys, userId: string): Promise<Remote[]> {
  const cached = remoteCache.get(userId);
  if (cached && Date.now() - cached.at < CACHE_MS) return cached.remotes;
  const hubs = await listHubs(keys);
  const lists = await Promise.all(hubs.map((h) => listRemotes(keys, h.id)));
  const remotes = hubs.flatMap((h, i) =>
    lists[i]!.map((r) => ({
      hubId: h.id,
      hubName: h.name,
      hubOnline: h.online,
      id: r.remote_id,
      name: String(r.remote_name || KINDS[r.category_id] || r.remote_id).slice(0, 60),
      category: r.category_id,
      brand: r.brand_id === LEARNED_BRAND ? null : (r.brand_name ?? null),
      index: typeof r.remote_index === "number" ? r.remote_index : null,
      learned: r.brand_id === LEARNED_BRAND,
    })),
  );
  remoteCache.set(userId, { at: Date.now(), remotes });
  return remotes;
}

function acRange(list: TuyaKeyList | null): AcRange {
  const ranges = list?.key_range ?? [];
  const temps = new Set<number>();
  const fans = new Set<number>();
  for (const r of ranges) for (const t of r.temp_list ?? []) {
    temps.add(t.temp);
    for (const f of t.fan_list ?? []) fans.add(f.fan);
  }
  return {
    modes: ranges.map((r) => MODES[r.mode]).filter((m): m is (typeof MODES)[number] => !!m),
    temps: [...temps].sort((a, b) => a - b),
    fans: [...fans].sort().map((f) => FANS[f]).filter((f): f is (typeof FANS)[number] => !!f),
  };
}

/** A remote's keys: its code-library keys, plus the codes the hub learned (sent as learned, they are proven). */
async function loadDetail(keys: TuyaKeys, userId: string, remote: Remote): Promise<Detail> {
  const cacheKey = `${userId}:${remote.hubId}:${remote.id}`;
  const cached = detailCache.get(cacheKey);
  if (cached && Date.now() - cached.at < CACHE_MS) return cached.detail;
  const [list, learned] = await Promise.all([
    remoteKeys(keys, remote.hubId, remote.id).catch((e) => {
      if (remote.learned && e instanceof TuyaError && e.code !== OFFLINE_CODE) return null; // learned codes suffice
      throw e;
    }),
    remote.category === AIR_CONDITIONER ? Promise.resolve([]) : learnedCodes(keys, remote.hubId, remote.id),
  ]);
  const byId = new Map<number, RemoteKey>();
  if (remote.category !== AIR_CONDITIONER) {
    for (const k of list?.key_list ?? []) {
      if (typeof k.key_id !== "number" || typeof k.key !== "string") continue;
      byId.set(k.key_id, { name: KEY_NAMES[k.key_id] ?? k.key, keyId: k.key_id, key: k.key, label: k.key_name ?? k.key });
    }
  }
  for (const c of learned) {
    const known = byId.get(c.id);
    byId.set(c.id, { name: KEY_NAMES[c.id] ?? known?.name ?? c.key, keyId: c.id, key: known?.key ?? c.key, label: c.key_name ?? known?.label ?? c.key, code: c.code });
  }
  const detail: Detail = { keys: [...byId.values()], ac: remote.category === AIR_CONDITIONER ? acRange(list) : undefined };
  detailCache.set(cacheKey, { at: Date.now(), detail });
  return detail;
}

/** The key a word names, by our name, Tuya's key, its label or a synonym. */
export function findKey(keys: RemoteKey[], wanted: string): RemoteKey | null {
  const w = norm(wanted);
  const target = SYNONYMS[w] ?? w;
  for (const k of keys) if ([k.name, k.key, k.label].some((a) => norm(a) === target)) return k;
  return null;
}

type Pick = { ok: true; remote: Remote } | { ok: false; result: Json };

/** By name or id (exact, then partial); without a name, the only remote of the wanted categories. */
export function pickRemote(remotes: Remote[], wanted: unknown, categories: number[], what: string): Pick {
  const names = remotes.map((r) => r.name);
  if (!remotes.length) return { ok: false, result: toolError("ir-no-remote", "The IR hub has no remotes. Add them in the Smart Life app first.", { remotes: [] }) };
  if (wanted === undefined || wanted === null || wanted === "") {
    const fit = remotes.filter((r) => categories.includes(r.category));
    if (fit.length === 1) return { ok: true, remote: fit[0]! };
    return { ok: false, result: toolError("ir-unknown-remote", `Pass remote as one of: ${names.join(", ")} (${fit.length ? "several" : "none"} ${what}).`, { remotes: names }) };
  }
  const w = String(wanted).trim().toLowerCase();
  const exact = remotes.filter((r) => r.name.toLowerCase() === w || r.id === String(wanted).trim());
  const partial = exact.length ? exact : remotes.filter((r) => r.name.toLowerCase().includes(w) || (KINDS[r.category] ?? "").toLowerCase() === w);
  if (partial.length === 1) return { ok: true, remote: partial[0]! };
  const why = partial.length ? `"${String(wanted).slice(0, 60)}" matches several remotes` : `No remote named "${String(wanted).slice(0, 60)}"`;
  return { ok: false, result: toolError("ir-unknown-remote", `${why}. Use one of: ${names.join(", ")}.`, { remotes: names }) };
}

/** Tuya's failure as a tool error the model can act on. */
export function tuyaFailure(e: unknown, origin: string): Json {
  if (!(e instanceof TuyaError)) throw e;
  if (e.code === OFFLINE_CODE) {
    return toolError("ir-offline", "The IR hub is offline in Tuya's cloud: it needs power and Wi-Fi (2.4 GHz). Tell the user; do not retry in a loop.", { tuya_code: e.code }, { retryable: true });
  }
  if (e.code === PERMISSION_CODE) {
    return toolError(
      "ir-permission",
      "Tuya refused: the cloud project may not control this device. In the Tuya project, the devices must be Controllable and the IR Control Hub Open Service authorized. Tell the user.",
      { tuya_code: e.code },
    );
  }
  if (e.code === 0) return toolError("ir-unreachable", `The relay could not reach Tuya: ${e.message}. Try again later.`, undefined, { retryable: true });
  return toolError("ir-error", `Tuya: ${e.message} (code ${e.code}). If the keys stopped working, the user can enter them again at ${origin}/#ir.`, { tuya_code: e.code });
}

const pause = (ms: number) => new Promise((r) => setTimeout(r, ms));
/** Between presses: an IR receiver misses a second signal that comes too soon. */
export const PRESS_GAP_MS = { value: 350 };

async function press(keys: TuyaKeys, remote: Remote, key: RemoteKey): Promise<void> {
  if (key.code) await sendLearnedCode(keys, remote.hubId, remote.id, key.code);
  else await sendKey(keys, remote.hubId, remote.id, { category_id: remote.category, key_id: key.keyId, key: key.key });
}

const describe = (r: Remote) => `${r.name} (${KINDS[r.category] ?? `category ${r.category}`}${r.brand ? `, ${r.brand}` : r.learned ? ", learned" : ""})`;

async function irRemotes(keys: TuyaKeys, userId: string): Promise<Json> {
  const remotes = await loadRemotes(keys, userId);
  const hubs = [...new Map(remotes.map((r) => [r.hubId, { hub: r.hubName, online: r.hubOnline }])).values()];
  const rows = await Promise.all(
    remotes.map(async (r) => {
      const detail = await loadDetail(keys, userId, r);
      const row: Json = { remote: r.name, kind: KINDS[r.category] ?? `category ${r.category}`, brand: r.brand, hub: r.hubName };
      if (detail.ac) {
        row.ac = detail.ac;
        const last = await acStatus(keys, r.hubId, r.id).catch(() => null);
        if (last) {
          row.last_sent = {
            power: last.power === "1" ? "on" : last.power === "0" ? "off" : null,
            mode: MODES[Number(last.mode)] ?? null,
            temp: last.temp ? Number(last.temp) : null,
            fan: FANS[Number(last.wind)] ?? null,
          };
        }
      } else row.keys = detail.keys.map((k) => k.name);
      return row;
    }),
  );
  const lines = rows.map((row, i) => {
    const r = remotes[i]!;
    if (row.ac) {
      const ac = row.ac as AcRange;
      const last = row.last_sent as Json | undefined;
      return `${describe(r)}: use ir_ac; modes ${ac.modes.join(", ") || "?"}; ${ac.temps.length ? `${ac.temps[0]}-${ac.temps.at(-1)} °C` : "temperatures ?"}; fan ${ac.fans.join(", ") || "?"}${last ? `. Last sent: ${[last.power, last.mode, last.temp && `${last.temp} °C`, last.fan && `fan ${last.fan}`].filter(Boolean).join(", ")}` : ""}`;
    }
    return `${describe(r)}: keys ${(row.keys as string[]).join(", ") || "none"}`;
  });
  const hubLines = hubs.map((h) => `Hub ${h.hub}: ${h.online ? "online" : "offline (commands will fail until it is back on Wi-Fi)"}`);
  const text = remotes.length ? [...hubLines, ...lines].join("\n") : hubs.length ? `${hubLines.join("\n")}\nNo remotes yet: add them in the Smart Life app.` : "Tuya shows no IR hub in the linked project.";
  return { content: [{ type: "text", text }], structuredContent: { hubs, remotes: rows } };
}

async function irSend(keys: TuyaKeys, userId: string, args: Json, mayPress?: (key: string) => boolean): Promise<Json> {
  const remotes = await loadRemotes(keys, userId);
  const nonAc = remotes.filter((r) => r.category !== AIR_CONDITIONER).map((r) => r.category);
  const picked = pickRemote(remotes, args.remote, [...new Set(nonAc)].length === 1 ? nonAc : [], "remotes to choose from");
  if (!picked.ok) return picked.result;
  const remote = picked.remote;
  if (remote.category === AIR_CONDITIONER) return toolError("ir-use-ac", `${remote.name} is an air conditioner: use ir_ac.`);
  const wanted = typeof args.key === "string" ? args.key : "";
  const detail = await loadDetail(keys, userId, remote);
  const key = findKey(detail.keys, wanted);
  if (!key) return toolError("ir-unknown-key", `${remote.name} has no key "${wanted.slice(0, 40)}". Its keys: ${detail.keys.map((k) => k.name).join(", ")}.`, { keys: detail.keys.map((k) => k.name) });
  // Asked of the key found, not of the word: synonyms and labels lead elsewhere.
  if (mayPress && !mayPress(key.name)) return toolError("policy-blocked", "A script may not press this IR key. Nothing was sent.");
  const times = Number.isInteger(args.times) ? Math.min(Math.max(args.times as number, 1), 10) : 1;
  for (let i = 0; i < times; i++) {
    if (i) await pause(PRESS_GAP_MS.value);
    await press(keys, remote, key);
  }
  const text = `Sent ${key.name}${times > 1 ? ` ×${times}` : ""} to ${remote.name} through ${remote.hubName}. The hub cannot see the device: confirm on screen or with the user if it matters.`;
  return { content: [{ type: "text", text }], structuredContent: { remote: remote.name, key: key.name, times, sent: true } };
}

async function irChannel(keys: TuyaKeys, userId: string, args: Json): Promise<Json> {
  const number = typeof args.number === "string" ? args.number : "";
  if (!/^[0-9]{1,5}$/.test(number)) return toolError("invalid-arguments", "number must be 1 to 5 digits, e.g. \"101\".");
  const remotes = await loadRemotes(keys, userId);
  const boxes = remotes.filter((r) => r.category === SET_TOP_BOX).length;
  const picked = pickRemote(remotes, args.remote, boxes ? [SET_TOP_BOX] : [TV], boxes ? "set-top boxes" : "TVs");
  if (!picked.ok) return picked.result;
  const remote = picked.remote;
  const detail = await loadDetail(keys, userId, remote);
  const digits = [...number].map((d) => findKey(detail.keys, d));
  const missing = [...number].filter((_, i) => !digits[i]);
  if (missing.length) return toolError("ir-unknown-key", `${remote.name} has no digit keys ${[...new Set(missing)].join(", ")}. Its keys: ${detail.keys.map((k) => k.name).join(", ")}.`);
  for (let i = 0; i < digits.length; i++) {
    if (i) await pause(PRESS_GAP_MS.value);
    await press(keys, remote, digits[i]!);
  }
  const text = `Typed ${number} on ${remote.name}. The hub cannot see the device: confirm on screen or with the user if it matters.`;
  return { content: [{ type: "text", text }], structuredContent: { remote: remote.name, number, sent: true } };
}

async function irAc(keys: TuyaKeys, userId: string, args: Json): Promise<Json> {
  if (args.power !== "on" && args.power !== "off") return toolError("invalid-arguments", "power must be \"on\" or \"off\".");
  const mode = args.mode === undefined ? undefined : MODES.indexOf(args.mode as (typeof MODES)[number]);
  const wind = args.fan === undefined ? undefined : FANS.indexOf(args.fan as (typeof FANS)[number]);
  const temp = args.temp;
  if (mode === -1 || wind === -1 || (temp !== undefined && !(Number.isInteger(temp) && (temp as number) >= 16 && (temp as number) <= 31))) {
    return toolError("invalid-arguments", "mode is cool, heat, auto, fan or dry; fan is auto, low, medium or high; temp is 16 to 31.");
  }
  const remotes = await loadRemotes(keys, userId);
  const picked = pickRemote(remotes, args.remote, [AIR_CONDITIONER], "air conditioners");
  if (!picked.ok) return picked.result;
  const remote = picked.remote;
  if (remote.category !== AIR_CONDITIONER) return toolError("ir-not-ac", `${remote.name} is not an air conditioner: use ir_send.`);
  const body = {
    power: args.power === "on" ? 1 : 0,
    category_id: remote.category,
    ...(remote.index !== null && { remote_index: remote.index }),
    ...(args.power === "on" && mode !== undefined && { mode }),
    ...(args.power === "on" && temp !== undefined && { temp: temp as number }),
    ...(args.power === "on" && wind !== undefined && { wind }),
  } as const;
  await sendAc(keys, remote.hubId, remote.id, body);
  const parts = [args.power, args.mode, temp !== undefined && `${temp} °C`, args.fan && `fan ${args.fan}`].filter(Boolean).join(", ");
  const text = `Sent ${parts} to ${remote.name} through ${remote.hubName}. The hub cannot read the unit: ask the user if it matters.`;
  return { content: [{ type: "text", text }], structuredContent: { remote: remote.name, power: args.power, mode: args.mode ?? null, temp: temp ?? null, fan: args.fan ?? null, sent: true } };
}

/** The user's Tuya keys, or the tool error to answer with. */
export async function irKeys(env: Env, userId: string, origin: string): Promise<{ ok: true; keys: TuyaKeys } | { ok: false; result: Json }> {
  const keys = await tuyaKeys(env, userId);
  if (keys === null) return { ok: false, result: toolError("ir-not-linked", `No IR hub is linked to this account. The user can link one at ${origin}/#ir.`) };
  if (keys === "unreadable") {
    return { ok: false, result: toolError("ir-not-linked", `The relay can no longer read this account's Tuya keys. The user must enter them again at ${origin}/#ir.`) };
  }
  return { ok: true, keys };
}

/** Runs an IR tool with the user's keys; Tuya's failures come back as tool errors. */
export async function irToolCall(
  keys: TuyaKeys,
  userId: string,
  origin: string,
  name: string,
  args: Json,
  mayPress?: (key: string) => boolean,
): Promise<Json> {
  try {
    if (name === "ir_remotes") return await irRemotes(keys, userId);
    if (name === "ir_send") return await irSend(keys, userId, args, mayPress);
    if (name === "ir_channel") return await irChannel(keys, userId, args);
    return await irAc(keys, userId, args);
  } catch (e) {
    forgetIrCache(userId); // the remotes may have changed
    return tuyaFailure(e, origin);
  }
}
