import { beforeAll, describe, expect, it } from "vitest";
import { DETAILS_CARD_URI, IMAGE_ORIGINS, KINDS, showDetails } from "../src/details-tool";
import { FREE_CALLS_PER_DAY } from "../src/plans";
import { createUser, getAccessToken, mcp, pairTv } from "./helpers";

const MOVIE = {
  kind: "movie",
  title: "Heat",
  year: "1995",
  app: "Netflix",
  image_url: "https://image.tmdb.org/t/p/w500/heat.jpg",
  summary: "A detective hunts a crew of thieves.",
  rating: { value: "8.3/10", source: "IMDb" },
  cast: [{ name: "Al Pacino", role: "Vincent Hanna" }, { name: "Robert De Niro" }],
  facts: [{ label: "Director", value: "Michael Mann" }],
};

const details = (input: unknown) => showDetails(input).structuredContent as Record<string, unknown>;
const words = (input: unknown) => (showDetails(input).content as { text: string }[]).map((c) => c.text).join("\n");
const refusal = (input: unknown) => {
  const { isError, structuredContent } = showDetails(input) as { isError?: boolean; structuredContent: { error: { code: string; message: string } } };
  expect(isError).toBe(true);
  expect(structuredContent.error.code).toBe("bad-args");
  return structuredContent.error.message;
};

describe("show_details", () => {
  it("returns the details for the card, and the same in words", () => {
    expect(details(MOVIE)).toEqual(MOVIE);
    const text = words(MOVIE);
    for (const part of ["Heat (1995)", "Netflix", "8.3/10 (IMDb)", "thieves", "Al Pacino (Vincent Hanna), Robert De Niro", "Director: Michael Mann"]) {
      expect(text).toContain(part);
    }
  });

  it("needs only kind and title; blank fields count as absent", () => {
    expect(details({ kind: "other", title: " فيلم " })).toEqual({ kind: "other", title: "فيلم" });
    expect(details({ kind: "music", title: "Song", subtitle: "", year: null, cast: [], facts: null })).toEqual({ kind: "music", title: "Song" });
    expect(words({ kind: "music", title: "Song" })).not.toMatch(/undefined|Cast|Rating/);
  });

  it("refuses anything else, naming the field", () => {
    expect(refusal(undefined)).toContain("kind is required");
    expect(refusal([])).toContain("object");
    expect(refusal({ kind: "movie" })).toContain("title is required");
    expect(refusal({ kind: "movie", title: "  " })).toContain("title is required");
    expect(refusal({ kind: "film", title: "x" })).toContain("kind must be one of: movie");
    expect(refusal({ kind: "movie", title: "x".repeat(201) })).toContain("title is longer than 200");
    expect(refusal({ kind: "movie", title: "x", year: 1995 })).toContain("year must be a string");
    expect(refusal({ kind: "movie", title: "x", toString: "y" })).toContain("toString is not a field");
    expect(refusal({ kind: "movie", title: "x", rating: { value: "8" } })).toContain("rating.source is required");
    expect(refusal({ kind: "movie", title: "x", cast: [{ name: "a" }, { role: "b" }] })).toContain("cast[1].name is required");
    expect(refusal({ kind: "movie", title: "x", cast: Array(13).fill({ name: "a" }) })).toContain("cast has more than 12");
    expect(refusal({ kind: "movie", title: "x", facts: Array(9).fill({ label: "a", value: "b" }) })).toContain("facts has more than 8");
  });

  it("keeps a picture only from an allowed https host", () => {
    const shown = (image_url: string) => details({ kind: "movie", title: "x", image_url }).image_url;
    for (const origin of IMAGE_ORIGINS) expect(shown(`${origin.replace("*", "is1-ssl")}/a.jpg`)).toBeDefined();
    for (const bad of [
      "http://image.tmdb.org/a.jpg",
      "https://example.com/a.jpg",
      "https://image.tmdb.org.example.com/a.jpg",
      "https://image.tmdb.org:8443/a.jpg",
      "https://user:pw@image.tmdb.org/a.jpg",
      "https://evilmzstatic.com/a.jpg",
      "https://mzstatic.com.example.com/a.jpg",
      "javascript:alert(1)",
      "data:image/png;base64,AAAA",
      "poster.jpg",
    ]) {
      expect(shown(bad), bad).toBeUndefined();
      expect(words({ kind: "movie", title: "x", image_url: bad })).toContain("no picture");
    }
  });
});

describe("show_details over /mcp", () => {
  let token: string;
  const ask = async (method: string, params?: unknown) => (await (await mcp(token, method, params)).json()) as { result?: any; error?: { code: number } };

  beforeAll(async () => {
    const user = await createUser();
    await pairTv(user); // never connects: offline
    token = (await getAccessToken(user)).access_token;
  });

  it("works with the TV offline and never counts against the Free limit", async () => {
    for (let i = 0; i <= FREE_CALLS_PER_DAY; i++) {
      const { result } = await ask("tools/call", { name: "show_details", arguments: MOVIE });
      expect(result.structuredContent).toEqual(MOVIE);
    }
    const tv = await ask("tools/call", { name: "info", arguments: {} });
    expect(tv.result.structuredContent.error.code).toBe("tv-offline"); // not plan-limit
  });

  it("links the tool to a card the relay serves", async () => {
    const { tools } = (await ask("tools/list")).result;
    const tool = tools.find((t: { name: string }) => t.name === "show_details");
    expect(tool._meta.ui.resourceUri).toBe(DETAILS_CARD_URI);
    expect(tool.annotations.readOnlyHint).toBe(true);
    expect(tool.inputSchema.properties.tv).toBeUndefined();

    const { resources } = (await ask("resources/list")).result;
    expect(resources).toMatchObject([{ uri: DETAILS_CARD_URI, mimeType: "text/html;profile=mcp-app" }]);
    const { contents } = (await ask("resources/read", { uri: DETAILS_CARD_URI })).result;
    expect(contents).toHaveLength(1);
    expect(contents[0]).toMatchObject({
      uri: DETAILS_CARD_URI,
      mimeType: "text/html;profile=mcp-app",
      _meta: { ui: { csp: { resourceDomains: IMAGE_ORIGINS } } },
    });
    const html: string = contents[0].text;
    expect(html).toMatch(/^<!doctype html>/);
    expect(html).not.toMatch(/innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval\(/);
    expect(html).not.toMatch(/(src|href)="/); // self-contained
    for (const kind of KINDS) expect(html).toContain(`data-icon="${kind}"`);
  });

  it("answers for resources it does not have", async () => {
    expect((await ask("resources/read", { uri: "ui://askremote/other.html" })).error?.code).toBe(-32002);
    expect((await ask("resources/read")).error?.code).toBe(-32002);
    expect((await ask("resources/templates/list")).result).toEqual({ resourceTemplates: [] });
  });
});
