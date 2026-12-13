// Signed-out home: what it is, set-up, what it can do, risks, sign-in.
import { escapeHtml } from "../util";
import { BRAND } from "./brand";
import { iconList, signInBlock } from "./components";
import { icon, type IconName } from "./icons";

const NAME = escapeHtml(BRAND.name);

/** Decoration only: a glass TV playing something, and the prompt that asked for it. */
const HERO_ART = `<svg class="hero-art" viewBox="0 0 560 420" aria-hidden="true">
<defs>
<linearGradient id="art-edge" x2="0" y2="1"><stop stop-color="var(--glass-edge)"/><stop offset="1" stop-color="var(--glass-edge-low)"/></linearGradient>
<radialGradient id="art-glow" cx=".15" cy=".1" r="1"><stop stop-color="var(--primary-container)"/><stop offset="1" stop-color="var(--primary-container)" stop-opacity="0"/></radialGradient>
</defs>
<rect x="205" y="376" width="150" height="16" rx="8" fill="var(--primary)"/>
<rect x="33" y="57" width="494" height="302" rx="40" fill="var(--glass)" stroke="url(#art-edge)" stroke-width="2"/>
<rect x="50" y="74" width="460" height="268" rx="26" fill="var(--surface)"/>
<rect x="50" y="74" width="460" height="268" rx="26" fill="url(#art-glow)"/>
<rect x="82" y="122" width="212" height="132" rx="22" fill="none" stroke="var(--primary)" stroke-width="4"/>
<rect x="91" y="131" width="194" height="114" rx="15" fill="var(--glass-raised)"/>
<path d="M176 166v44l36-22z" fill="var(--primary)" stroke="var(--primary)" stroke-width="7" stroke-linejoin="round"/>
<g fill="var(--glass-raised)" stroke="url(#art-edge)"><rect x="318" y="122" width="160" height="60" rx="16"/><rect x="318" y="194" width="160" height="60" rx="16"/></g>
<rect x="82" y="300" width="396" height="8" rx="4" fill="var(--outline)"/>
<rect x="82" y="300" width="150" height="8" rx="4" fill="var(--primary)"/>
<circle cx="232" cy="304" r="10" fill="var(--primary)"/>
<rect x="82" y="274" width="110" height="10" rx="5" fill="var(--outline)"/>
<path d="M222 8h302a36 36 0 0 1 36 36v26a10 10 0 0 1-10 10H222a36 36 0 0 1 0-72z" fill="var(--primary)"/>
<text x="373" y="53" text-anchor="middle" font-size="26" font-weight="500" fill="var(--on-primary)">Play lofi on YouTube</text>
</svg>`;

const ABILITIES: [IconName, title: string, text: string][] = [
  ["eye", "See the screen", "Reads what is on the TV, or takes a screenshot."],
  ["remote", "Press the remote", "Moves around, selects, goes back and home."],
  ["open", "Open apps and links", "Starts an app or goes straight to a page in it."],
  ["keyboard", "Type", "Fills in search boxes, in any language."],
  ["play", "Control playback", "Play, pause, skip and seek."],
  ["volume", "Set the volume", "Up, down, mute or an exact level."],
];

/** `id="plan"`: a signed-out visitor following /#plan lands on the sign-in, then on the account page's plan. */
export function landingBody(origin: string, signupOpen: boolean): string {
  return `<section class="hero">
<div>
<h1>${escapeHtml(BRAND.tagline)}</h1>
<p class="lead">${NAME} lets your AI agent read the TV's screen and press its remote, at home or from anywhere.</p>
<div class="actions"><a class="btn primary" href="#start">Get started</a><a class="btn" href="/pricing">Pricing</a></div>
</div>
${HERO_ART}
</section>

<section class="block" id="start">
<h2>Set up in three steps</h2>
<ol class="setup">
<li class="card"><h3>Install the app on your TV</h3>
<p>On the TV, open Downloader and enter <code>${escapeHtml(new URL(origin).host)}/apk</code></p>
<p>Or <a href="/apk">download the APK</a> and sideload it.</p></li>
<li class="card"><h3>Pair the TV</h3>
<p>Open the app on the TV, turn on Remote control and scan the code with your phone. Then type the last 4 letters shown on the TV.</p></li>
<li class="card"><h3>Add the MCP URL to your AI app</h3>
<code class="url">${escapeHtml(`${origin}/mcp`)}</code>
<p class="muted">On your LAN you can also point a client at <code>http://&lt;tv-ip&gt;:8765/mcp</code> with the server's auth token.</p></li>
</ol>
</section>

<section class="block">
<h2>What your agent can do</h2>
<ul class="tiles">${ABILITIES.map(([name, title, text]) => `<li class="card">${icon(name)}<h3>${title}</h3><p>${text}</p></li>`).join("")}</ul>
</section>

<section class="block">
<h2>Works with</h2>
<div class="two">
<div class="card"><h3>From anywhere, through this relay</h3><p class="names">Claude, ChatGPT, Gemini</p></div>
<div class="card"><h3>On your LAN, straight to the TV</h3><p class="names">Claude Code, Cursor, opencode</p></div>
</div>
<p class="muted">These products belong to their owners. ${NAME} is independent and not endorsed by them.</p>
</section>

<section class="block" id="risks">
<h2>Permissions &amp; risks</h2>
<div class="card">
${iconList([
  ["eye", "Uses an Android <strong>accessibility service</strong> to read the screen and send input. That lets it see whatever the TV shows."],
  ["plug", "Optional <strong>ADB power mode</strong> turns on USB debugging for more control. Off by default; not recommended unless you know what ADB allows."],
  ["download", "<strong>Sideload only.</strong> Not on Google Play. Install only from this site."],
  ["alert", "Purchases and sign-outs need an extra confirmation, but the AI agent gives it, not you. <strong>Assume an agent can do anything you could do with the remote.</strong>"],
])}
</div>
</section>

<section class="block" id="plan">
<h2>Sign in</h2>
${signInBlock(signupOpen, "Accounts link your TVs to AI apps through the relay.")}
</section>`;
}
