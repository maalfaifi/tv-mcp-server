// The `show_details` tool: the AI app hands over what it knows about a title, the relay checks it and returns it for the
// details card (pages/details-card.ts) to draw. Never contacts a TV, so it works while the TV is off.
import { toolError, type Json } from "./tool-result";

/** AI apps may keep the card they read from this address: a card that needs a different result needs a new one. */
export const DETAILS_CARD_URI = "ui://askremote/details.html";

export const KINDS = ["movie", "series", "music", "video", "live", "other"] as const;
export type Kind = (typeof KINDS)[number];

/** Where posters may come from (`*.` = any subdomain). The card's content policy blocks every other host.
 *  The privacy page names them: pages/legal.ts. */
export const IMAGE_ORIGINS = [
  "https://image.tmdb.org",
  "https://i.ytimg.com",
  "https://upload.wikimedia.org",
  "https://m.media-amazon.com",
  "https://*.mzstatic.com",
  "https://i.scdn.co",
];

/** The parts of JSON Schema this tool's input uses. */
type Schema = { description?: string } & (
  | { type: "string"; maxLength?: number; enum?: readonly string[] }
  | { type: "array"; maxItems: number; items: Schema }
  | { type: "object"; properties: Record<string, Schema>; required: string[]; additionalProperties: false }
);

const text = (maxLength: number, description: string): Schema => ({ type: "string", maxLength, description });

const INPUT: Schema = {
  type: "object",
  properties: {
    kind: { type: "string", enum: KINDS, description: "What it is. live: a TV channel or live event." },
    title: text(200, "Title of the film, series, song, video or programme."),
    subtitle: text(200, "Episode, artist or channel."),
    year: text(20, 'Year or years, such as "1995" or "2008-2013".'),
    app: text(60, "The TV app it plays in."),
    image_url: text(
      1000,
      `Poster, cover or thumbnail: a direct image link you have seen, never one you made up. Hosts: ${IMAGE_ORIGINS.map((o) => o.slice("https://".length)).join(", ")}; for a YouTube video https://i.ytimg.com/vi/<video id>/hqdefault.jpg.`,
    ),
    summary: text(1000, "A few sentences, without spoilers."),
    rating: {
      type: "object",
      description: "A published rating you looked up.",
      properties: { value: text(20, 'Such as "8.3/10" or "87%".'), source: text(60, 'Who rates it, such as "IMDb".') },
      required: ["value", "source"],
      additionalProperties: false,
    },
    cast: {
      type: "array",
      description: "Main cast, most important first.",
      maxItems: 12,
      items: {
        type: "object",
        properties: { name: text(100, "The person."), role: text(100, "Who they play.") },
        required: ["name"],
        additionalProperties: false,
      },
    },
    facts: {
      type: "array",
      description: "Other facts worth showing, such as director, runtime or album.",
      maxItems: 8,
      items: {
        type: "object",
        properties: { label: text(60, "Such as Director."), value: text(200, "The fact.") },
        required: ["label", "value"],
        additionalProperties: false,
      },
    },
  },
  required: ["kind", "title"],
  additionalProperties: false,
};

interface Details {
  kind: Kind;
  title: string;
  subtitle?: string;
  year?: string;
  app?: string;
  image_url?: string;
  summary?: string;
  rating?: { value: string; source: string };
  cast?: { name: string; role?: string }[];
  facts?: { label: string; value: string }[];
}

export const SHOW_DETAILS_TOOL = {
  name: "show_details",
  title: "Show a details card",
  description:
    'Show the user a card about what is playing on the TV, or a title they ask about ("what is this?", "who is in it?"): poster, cast, rating, facts. You supply the details; this does not read the TV. To identify what is playing, call snapshot first, and screenshot only if that is not enough, since video often captures black. Cannot identify it? Ask the user instead of guessing. Give only facts you are confident in, in the user\'s language, and leave out the rest.',
  inputSchema: INPUT,
  annotations: { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  _meta: { ui: { resourceUri: DETAILS_CARD_URI } },
};

class BadInput extends Error {}

/** `value` as `schema` describes it, trimmed; undefined when blank, as models fill in what they do not know. */
function read(schema: Schema, value: unknown, path: string): unknown {
  if (value === undefined || value === null) return undefined;
  switch (schema.type) {
    case "string": {
      if (typeof value !== "string") throw new BadInput(`${path} must be a string`);
      const trimmed = value.trim();
      if (schema.maxLength && trimmed.length > schema.maxLength) throw new BadInput(`${path} is longer than ${schema.maxLength} characters`);
      if (schema.enum && !schema.enum.includes(trimmed)) throw new BadInput(`${path} must be one of: ${schema.enum.join(", ")}`);
      return trimmed || undefined;
    }
    case "array": {
      if (!Array.isArray(value)) throw new BadInput(`${path} must be a list`);
      if (value.length > schema.maxItems) throw new BadInput(`${path} has more than ${schema.maxItems} items`);
      const items = value.map((item, i) => read(schema.items, item, `${path}[${i}]`)).filter((item) => item !== undefined);
      return items.length ? items : undefined;
    }
    case "object": {
      if (typeof value !== "object" || Array.isArray(value)) throw new BadInput(`${path} must be an object`);
      const at = (key: string) => (path ? `${path}.${key}` : key);
      const unknown = Object.keys(value).find((key) => !Object.hasOwn(schema.properties, key));
      if (unknown !== undefined) throw new BadInput(`${at(unknown.slice(0, 60))} is not a field`);
      const fields = Object.entries(schema.properties)
        .map(([key, field]) => [key, read(field, (value as Json)[key], at(key))] as const)
        .filter(([, field]) => field !== undefined);
      const missing = schema.required.find((key) => !fields.some(([name]) => name === key));
      if (missing) throw new BadInput(`${at(missing)} is required`);
      return Object.fromEntries(fields);
    }
  }
}

/** The link in its normal form, or undefined when the card could not load it. */
function posterUrl(link: string): string | undefined {
  const url = URL.parse(link);
  if (!url || url.username || url.password) return undefined;
  const allowed = IMAGE_ORIGINS.some((origin) => {
    const [scheme, subdomains] = origin.split("*");
    return subdomains === undefined ? url.origin === origin : url.origin.startsWith(scheme!) && url.origin.endsWith(subdomains);
  });
  return allowed ? url.href : undefined;
}

/** The card in words, for the model and for AI apps that show no cards. */
function inWords(d: Details): string {
  const lines = [
    `${d.title}${d.year ? ` (${d.year})` : ""}`,
    d.subtitle,
    `Kind: ${d.kind}`,
    d.app && `App: ${d.app}`,
    d.rating && `Rating: ${d.rating.value} (${d.rating.source})`,
    d.summary,
    d.cast && `Cast: ${d.cast.map((c) => (c.role ? `${c.name} (${c.role})` : c.name)).join(", ")}`,
    ...(d.facts ?? []).map((f) => `${f.label}: ${f.value}`),
  ];
  return lines.filter(Boolean).join("\n");
}

export function showDetails(input: unknown): Json {
  let details: Details;
  try {
    details = read(INPUT, input ?? {}, "") as Details;
  } catch (err) {
    if (!(err instanceof BadInput)) throw err;
    return toolError("bad-args", `show_details: ${err.message}.`);
  }
  const { image_url: link, ...rest } = details;
  const poster = link && posterUrl(link);
  const shown: Details = poster ? { ...rest, image_url: poster } : rest;
  const notes = [
    "Where the AI app can show cards, the user now sees this as one: answer their question briefly, without repeating it all.",
    link && !poster ? "The card has no picture: image_url is not an https link to an allowed host." : "",
  ];
  return {
    content: [
      { type: "text", text: inWords(shown) },
      { type: "text", text: notes.filter(Boolean).join(" ") },
    ],
    structuredContent: { ...shown },
  };
}
