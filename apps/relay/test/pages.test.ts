import { describe, expect, it } from "vitest";
import { BRAND } from "../src/pages/brand";
import { fetchRelay } from "./helpers";

describe("public pages", () => {
  it("landing shows quick start, risks, APK link and brand", async () => {
    const res = await fetchRelay("/");
    const html = await res.text();
    expect(res.status).toBe(200);
    for (const s of ['id="start"', 'id="risks"', 'href="/apk"', "/mcp", BRAND.name, 'href="/privacy"', 'href="/terms"']) expect(html).toContain(s);
    expect(html.toLowerCase()).not.toContain("telly");
  });

  it("pricing renders plans with redeem disabled", async () => {
    const html = await (await fetchRelay("/pricing")).text();
    expect(html).toContain("Free");
    expect(html).toContain("Pro");
    expect(html).toContain("<button type=\"button\" disabled>Redeem</button>");
    expect(html).not.toContain('action="/redeem"');
    expect(html).not.toMatch(/daily|per day|tool calls|higher limits/i);
    expect((await fetchRelay("/redeem", { method: "POST" })).status).toBe(404);
  });

  it("privacy and terms are placeholders", async () => {
    for (const p of ["/privacy", "/terms"]) {
      const res = await fetchRelay(p);
      expect(res.status).toBe(200);
      expect(await res.text()).toContain("Coming soon");
    }
  });
});
