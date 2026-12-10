// GET/HEAD /apk: the TV server APK (bundled in `public/` by `npm run copy-apk`), for the TV's Downloader app.
import type { Env } from "./env";

export const APK_FILE = "androidtv-mcp-server.apk";

export async function apkDownload(request: Request, env: Env): Promise<Response> {
  const asset = await env.ASSETS.fetch(new Request(new URL(`/${APK_FILE}`, request.url), { method: request.method }));
  if (!asset.ok) return new Response("No APK bundled with this relay.\n", { status: 404, headers: { "Content-Type": "text/plain; charset=utf-8" } });
  const headers = new Headers({
    "Content-Type": "application/vnd.android.package-archive",
    "Content-Disposition": `attachment; filename="${APK_FILE}"`,
    "Cache-Control": "no-cache",
  });
  const length = asset.headers.get("Content-Length");
  if (length) headers.set("Content-Length", length);
  const etag = asset.headers.get("ETag");
  if (etag) headers.set("ETag", etag);
  return new Response(request.method === "HEAD" ? null : asset.body, { status: 200, headers });
}
