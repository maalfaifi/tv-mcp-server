// Signed-out home: what it is, quick start, risks, sign-in.
import { escapeHtml } from "../util";
import { BRAND } from "./brand";
import { page, signInBlock } from "./layout";

const b = escapeHtml(BRAND.name);

/** `id="plan"`: a signed-out visitor following /#plan lands on the sign-in, then on the account page's plan. */
export function landingBody(origin: string, signupOpen: boolean): string {
  const mcp = escapeHtml(`${origin}/mcp`);
  return `<h1>${escapeHtml(BRAND.tagline)}</h1>
<p>${b} runs a small MCP server on your Android TV. Your agent reads the screen and presses the remote:
from Claude Code, Cursor or opencode on your LAN, or from Claude, ChatGPT and Gemini through this relay.</p>
<p><a class="btn primary" href="#start">Get started</a></p>
<section class="card" id="start"><h2>Quick start</h2>
<ol class="quick">
<li><strong>Sideload the APK.</strong> On the TV, open Downloader and enter <code>${escapeHtml(new URL(origin).host)}/apk</code>.
Or <a href="/apk">download the APK</a>.</li>
<li><strong>Pair.</strong> Open the app on the TV, turn on Remote control and scan the code with your phone.</li>
<li><strong>Add the MCP URL to your client.</strong><code class="url">${mcp}</code>
<span class="muted">On your LAN you can also point a client at <code>http://&lt;tv-ip&gt;:8765/mcp</code> with the server's auth token.</span></li>
</ol></section>
<section class="card" id="risks"><h2>Permissions &amp; risks</h2>
<ul>
<li>Uses an Android <strong>accessibility service</strong> to read the screen and send input. That lets it see whatever the TV shows.</li>
<li>Optional <strong>ADB power mode</strong> turns on USB debugging for more control. Off by default; not recommended unless you know what ADB allows.</li>
<li><strong>Sideload only.</strong> Not on Google Play. Install only from this site.</li>
<li>Purchases and sign-outs need an extra confirmation, but the AI agent gives it, not you. Assume an agent can do anything you could do with the remote.</li>
</ul></section>
<h2 id="plan">Sign in</h2>
${signInBlock(signupOpen, "Accounts link your TVs to AI apps through the relay.")}`;
}
