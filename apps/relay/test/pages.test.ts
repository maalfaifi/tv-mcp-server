import { describe, expect, it } from "vitest";
import { BRAND, PRO_PRICE, CONTACT_EMAIL } from "../src/pages/brand";
import { SCRIPT_URL, STYLES_URL } from "../src/pages/assets";
import { STYLES } from "../src/pages/styles";
import { FREE_CALLS_PER_DAY } from "../src/plans";
import { TOKENS_CSS } from "../src/generated/tokens";
import { connectTv, createUser, fetchRelay, getAccessToken, pairTv } from "./helpers";

describe("public pages", () => {
  it("landing shows quick start, risks, APK link and brand", async () => {
    const res = await fetchRelay("/");
    const html = await res.text();
    expect(res.status).toBe(200);
    for (const s of ['id="start"', 'id="risks"', `href="${BRAND.releases}"`, "/mcp", BRAND.name, 'href="/privacy"', 'href="/terms"']) expect(html).toContain(s);
    expect(html.toLowerCase()).not.toContain("telly");
  });

  it("every public page has a meta description", async () => {
    for (const path of ["/", "/pricing", "/privacy", "/terms"]) {
      const html = await (await fetchRelay(path)).text();
      expect(html, path).toMatch(/<meta name="description" content="[^"]{20,}">/);
    }
  });

  it("pages preload the current stylesheet and script", async () => {
    const link = (await fetchRelay("/pricing")).headers.get("Link");
    expect(link).toBe(`<${STYLES_URL}>; rel=preload; as=style, <${SCRIPT_URL}>; rel=preload; as=script`);
  });

  it("pricing shows the daily limit and links to the account page's redeem form", async () => {
    const html = await (await fetchRelay("/pricing")).text();
    const [free, pro] = [...html.matchAll(/<section class="card plan">.*?<\/section>/gs)].map((m) => m[0]) as [string, string];
    expect(free).toContain("<h2>Free</h2>");
    expect(free).toContain(`<dt>Relay calls per day</dt><dd>${FREE_CALLS_PER_DAY}</dd>`);
    expect(pro).toContain("<h2>Pro</h2>");
    expect(pro).toContain(PRO_PRICE);
    expect(pro).toContain("<dt>Relay calls per day</dt><dd>Unlimited</dd>");
    for (const plan of [free, pro]) {
      expect(plan).toContain("<dt>TVs and AI apps</dt><dd>Unlimited</dd>");
      expect(plan).toContain("<dt>LAN use (no relay)</dt><dd>Unlimited</dd>");
    }
    expect(html).not.toContain("being finalized");
    expect(html).not.toContain("<form");
    expect(html).toContain('href="/#plan"');
    // The link's target exists signed out (the sign-in) and signed in (the form).
    const { cookie } = await createUser();
    expect(await (await fetchRelay("/")).text()).toContain('id="plan"');
    expect(await (await fetchRelay("/", { headers: { Cookie: cookie } })).text()).toMatch(/id="plan".*action="\/plan\/redeem"/s);
  });

  it("landing keeps every risk statement", async () => {
    const html = await (await fetchRelay("/")).text();
    const risks = /id="risks".*?<\/section>/s.exec(html)![0].replace(/<[^>]+>/g, "");
    for (const s of [
      "accessibility service to read the screen and send input. That lets it see whatever the TV shows.",
      "ADB power mode turns on USB debugging for more control. Off by default; not recommended",
      "Sideload only. Not on Google Play. Install only from this site.",
      "Purchases and sign-outs need an extra confirmation, but the AI agent gives it, not you. Assume an agent can do anything you could do with the remote.",
    ]) {
      expect(risks).toContain(s);
    }
  });

  it("security.txt gives only the public contact and an expiry within a year", async () => {
    const res = await fetchRelay("/.well-known/security.txt");
    expect(res.status).toBe(200);
    expect(res.headers.get("Content-Type")).toBe("text/plain; charset=utf-8");
    const text = await res.text();
    expect(text.match(/[^\s:]+@\S+/g)).toEqual([CONTACT_EMAIL]);
    expect(text).toMatch(/^Canonical: https:\/\/\S+\/\.well-known\/security\.txt$/m);
    const days = (Date.parse(/^Expires: (.+)$/m.exec(text)![1]!) - Date.now()) / 86_400_000;
    expect(days).toBeGreaterThan(30);
    expect(days).toBeLessThan(365);
  });

  it("no public page carries a placeholder", async () => {
    for (const p of ["/", "/pricing", "/privacy", "/terms"]) {
      const res = await fetchRelay(p);
      expect(res.status).toBe(200);
      expect(await res.text()).not.toMatch(/coming soon|TBA|\{\{/i);
    }
  });
});

describe("account page", () => {
  const home = async (cookie: string) => (await fetchRelay("/", { headers: { Cookie: cookie } })).text();

  it("leads with the next step: link a TV, then add the MCP URL, then nothing", async () => {
    const user = await createUser();
    const next = (html: string) => /<section class="card next"><h2>(.*?)<\/h2>/.exec(html)?.[1];
    expect(next(await home(user.cookie))).toBe("Link your TV");
    const tv = await pairTv(user);
    expect(next(await home(user.cookie))).toBe("Add your TV to your AI");
    expect(await home(user.cookie)).toContain("Offline</span>");
    await connectTv(tv);
    expect(await home(user.cookie)).toContain("Online</span>");
    await getAccessToken(user);
    const done = await home(user.cookie);
    expect(next(done)).toBeUndefined();
    expect(done).toContain('data-copy="https://relay.example/mcp"');
  });

  it("links to each of its sections", async () => {
    const html = await home((await createUser()).cookie);
    for (const id of ["tvs", "apps", "plan", "security"]) {
      expect(html).toContain(`href="#${id}"`);
      expect(html).toContain(`<section id="${id}"`);
    }
  });

  it("shows a Free user's calls as a progress bar", async () => {
    expect(await home((await createUser()).cookie)).toContain(`<progress max="${FREE_CALLS_PER_DAY}" value="0" aria-labelledby="usage">`);
  });
});

describe("every page", () => {
  it("links versioned assets and has nothing inline that the CSP blocks", async () => {
    const { cookie } = await createUser();
    const counted = " https://static.cloudflareinsights.com";
    for (const [path, headers, scripts] of [["/", {}, counted], ["/", { Cookie: cookie }, ""], ["/pricing", {}, counted], ["/privacy", {}, counted], ["/terms", {}, counted], ["/pair", {}, ""], ["/pair", { Cookie: cookie }, ""], ["/nope", {}, ""]] as const) {
      const res = await fetchRelay(path, { headers });
      const html = await res.text();
      expect(res.headers.get("Content-Security-Policy")).toBe(
        `default-src 'none'; script-src 'self'${scripts}; style-src 'self'; img-src 'self' data:; connect-src 'self'; base-uri 'none'; frame-ancestors 'none'`,
      );
      expect(html).not.toMatch(/\sstyle=|<style|\son[a-z]+=|<script(?! src="\/app\.js\?v=[0-9a-f]+" defer>)/);
      const css = /<link rel="stylesheet" href="(\/app\.css\?v=[0-9a-f]+)">/.exec(html)![1]!;
      expect((await fetchRelay(css)).headers.get("Content-Type")).toContain("text/css");
    }
  });
});

describe("the stylesheet", () => {
  it("takes every colour from design/tokens.json; it and the drawings name no unknown variable", async () => {
    const own = STYLES.replace(TOKENS_CSS, "");
    const landing = await (await fetchRelay("/")).text(); // has the mark and the hero art
    expect(own).not.toBe(STYLES);
    expect(own).not.toMatch(/#[0-9a-f]{3,8}\b(?=[^{}]*[;}])|\b(rgb|hsl|oklch)a?\(/i);
    for (const [, name] of (own + landing).matchAll(/var\((--[\w-]+)/g)) expect(TOKENS_CSS).toContain(`${name}:`);
  });
});
