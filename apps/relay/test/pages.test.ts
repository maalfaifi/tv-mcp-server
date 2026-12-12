import { describe, expect, it } from "vitest";
import { BRAND } from "../src/pages/brand";
import { FREE_CALLS_PER_DAY } from "../src/plans";
import { createUser, fetchRelay } from "./helpers";

describe("public pages", () => {
  it("landing shows quick start, risks, APK link and brand", async () => {
    const res = await fetchRelay("/");
    const html = await res.text();
    expect(res.status).toBe(200);
    for (const s of ['id="start"', 'id="risks"', 'href="/apk"', "/mcp", BRAND.name, 'href="/privacy"', 'href="/terms"']) expect(html).toContain(s);
    expect(html.toLowerCase()).not.toContain("telly");
  });

  it("pricing shows the daily limit and links to the account page's redeem form", async () => {
    const html = await (await fetchRelay("/pricing")).text();
    expect(html).toContain(`<th scope="row">Relay calls per day</th><td>${FREE_CALLS_PER_DAY}</td><td>Unlimited</td>`);
    expect(html).toContain('<th scope="row">TVs and AI apps</th><td>Unlimited</td><td>Unlimited</td>');
    expect(html).not.toContain("being finalized");
    expect(html).not.toContain("<form");
    expect(html).toContain('href="/#plan"');
    // The link's target exists signed out (the sign-in) and signed in (the form).
    const { cookie } = await createUser();
    expect(await (await fetchRelay("/")).text()).toContain('id="plan"');
    expect(await (await fetchRelay("/", { headers: { Cookie: cookie } })).text()).toMatch(/id="plan".*action="\/plan\/redeem"/s);
  });

  it("no public page carries a placeholder", async () => {
    for (const p of ["/", "/pricing", "/privacy", "/terms"]) {
      const res = await fetchRelay(p);
      expect(res.status).toBe(200);
      expect(await res.text()).not.toMatch(/coming soon|TBA|\{\{/i);
    }
  });
});
