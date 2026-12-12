// Signed-out home: what it is, set-up, what it can do, risks, sign-in.
import { escapeHtml } from "../util";
import { BRAND } from "./brand";
import { iconList, signInBlock } from "./components";
import { icon, type IconName } from "./icons";

const NAME = escapeHtml(BRAND.name);

/** Decoration only: a TV playing something, and the prompt that asked for it. */
const HERO_ART = `<svg class="hero-art" viewBox="0 0 560 420" aria-hidden="true">
<rect y="48" width="560" height="372" rx="56" fill="var(--primary-container)"/>
<rect x="72" y="84" width="416" height="248" rx="32" fill="var(--primary)"/>
<rect x="84" y="96" width="392" height="224" rx="22" fill="var(--surface)"/>
<rect x="220" y="352" width="120" height="14" rx="7" fill="var(--primary)"/>
<rect x="110" y="128" width="184" height="112" rx="20" fill="none" stroke="var(--primary)" stroke-width="4"/>
<rect x="118" y="136" width="168" height="96" rx="14" fill="var(--primary-container)"/>
<path d="M192 164v40l32-20z" fill="var(--on-primary-container)" stroke="var(--on-primary-container)" stroke-width="6" stroke-linejoin="round"/>
<g fill="var(--surface-2)"><rect x="314" y="136" width="136" height="44" rx="12"/><rect x="314" y="188" width="136" height="44" rx="12"/><rect x="118" y="284" width="332" height="8" rx="4"/></g>
<rect x="118" y="284" width="132" height="8" rx="4" fill="var(--primary)"/>
<circle cx="250" cy="288" r="9" fill="var(--primary)"/>
<rect x="118" y="256" width="96" height="10" rx="5" fill="var(--outline)"/>
<path d="M214 8h302a36 36 0 0 1 36 36v26a10 10 0 0 1-10 10H214a36 36 0 0 1 0-72z" fill="var(--text)"/>
<text x="365" y="53" text-anchor="middle" font-size="26" font-weight="500" fill="var(--bg)">Play lofi on YouTube</text>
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
<ul class="tiles">${ABILITIES.map(([name, title, text]) => `<li>${icon(name)}<h3>${title}</h3><p>${text}</p></li>`).join("")}</ul>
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
