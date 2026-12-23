import { env } from "cloudflare:workers";
import { describe, expect, it } from "vitest";
import { apkDownload } from "../src/apk";
import type { Env } from "../src/env";
import { fetchRelay } from "./helpers";

const bytes = new Uint8Array([0x50, 0x4b, 3, 4, 9, 9]);
const withAssets = (ok: boolean, version = "0.4.1\n") =>
  ({ ...env, ASSETS: { fetch: async (r: Request) => (!ok || (r.url.endsWith(".version") && !version) ? new Response("", { status: 404 })
    : r.url.endsWith(".version") ? new Response(version) : new Response(bytes, { headers: { "Content-Length": "6" } })) } }) as unknown as Env;

describe("/apk", () => {
  it("serves the bundled APK as a package-archive download", async () => {
    const res = await apkDownload(new Request("https://relay.example/apk"), withAssets(true));
    expect(res.status).toBe(200);
    expect(res.headers.get("Content-Type")).toBe("application/vnd.android.package-archive");
    expect(res.headers.get("Content-Disposition")).toBe('attachment; filename="androidtv-mcp-server.apk"');
    expect(res.headers.get("Cache-Control")).toBe("no-cache");
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(bytes);
    const head = await apkDownload(new Request("https://relay.example/apk", { method: "HEAD" }), withAssets(true));
    expect(head.status).toBe(200);
    expect(head.body).toBeNull();
    for (const r of [res, head]) expect(r.headers.get("X-App-Version")).toBe("0.4.1");
  });

  it("serves an APK of unknown version without naming one", async () => {
    const res = await apkDownload(new Request("https://relay.example/apk"), withAssets(true, ""));
    expect(res.status).toBe(200);
    expect(res.headers.has("X-App-Version")).toBe(false);
  });

  it("404 with a plain message when no APK is bundled", async () => {
    const res = await apkDownload(new Request("https://relay.example/apk"), withAssets(false));
    expect(res.status).toBe(404);
    expect(await res.text()).toContain("No APK");
  });

  it("is routed for GET and HEAD on /apk, /apk/ and /askremote.apk, not POST", async () => {
    for (const path of ["/apk", "/apk/", "/askremote.apk"]) {
      for (const method of ["GET", "HEAD"]) {
        const res = await fetchRelay(path, { method });
        expect([200, 404]).toContain(res.status);
        if (res.status === 200) expect(res.headers.get("Content-Type")).toBe("application/vnd.android.package-archive");
        else expect(res.headers.get("Content-Type")).toContain("text/plain");
        await res.body?.cancel();
      }
    }
    expect((await fetchRelay("/apk", { method: "POST" })).status).toBe(405);
  });
});
