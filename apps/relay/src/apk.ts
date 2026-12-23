// GET/HEAD /apk (short, to type) and /askremote.apk (opened by the app's update button: the TV's Downloader app downloads
// an opened link only when it ends in .apk): the TV server APK, bundled in `public/` by `npm run copy-apk`. The app reads
// its version from a HEAD (protocol/relay.md section 4).
import type { Env } from "./env";

export const APK_FILE = "androidtv-mcp-server.apk";
/** The bundled APK's version, written beside it by scripts/copy-apk.mjs. */
export const VERSION_FILE = "androidtv-mcp-server.version";

const bundled = (request: Request, env: Env, file: string, method: string) =>
  env.ASSETS.fetch(new Request(new URL(`/${file}`, request.url), { method }));

export async function apkDownload(request: Request, env: Env): Promise<Response> {
  const [asset, version] = await Promise.all([bundled(request, env, APK_FILE, request.method), bundled(request, env, VERSION_FILE, "GET")]);
  if (!asset.ok) return new Response("No APK bundled with this relay.\n", { status: 404, headers: { "Content-Type": "text/plain; charset=utf-8" } });
  const headers = new Headers({
    "Content-Type": "application/vnd.android.package-archive",
    "Content-Disposition": `attachment; filename="${APK_FILE}"`,
    "Cache-Control": "no-cache",
  });
  if (version.ok) headers.set("X-App-Version", (await version.text()).trim());
  const length = asset.headers.get("Content-Length");
  if (length) headers.set("Content-Length", length);
  const etag = asset.headers.get("ETag");
  if (etag) headers.set("ETag", etag);
  return new Response(request.method === "HEAD" ? null : asset.body, { status: 200, headers });
}
