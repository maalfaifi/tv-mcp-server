// The landing page's scene: someone asks on a phone, the TV does it. Same story as the marketing video.
// Three requests in one loop; show only what passes in docs/reports/live-suite-results.md.
// The SVG as drawn is the still picture (no script, reduced motion); HERO_SCRIPT, part of /app.js, plays it.

/** Apple-style continuous corner ("squircle"): each corner a smooth curve reaching 1.53 r along the edges, not a
 *  circle arc. Same look as the page's CSS `corner-shape: squircle`, which SVG shapes cannot use. */
const CORNER: [number, number][] = [[1.52866, 0], [1.08849, 0], [0.8684, 0], [0.63149, 0.07491], [0.37282, 0.16905], [0.16905, 0.37282],
  [0.07491, 0.63149], [0, 0.8684], [0, 1.08849], [0, 1.52866]];
export function squircle(x: number, y: number, w: number, h: number, radius: number): string {
  const r = Math.min(radius, Math.min(w, h) / 2 / 1.52866);
  const n = (v: number): string => String(Math.round(v * 100) / 100);
  const corners: ((a: number, b: number) => [number, number])[] = [
    (a, b) => [x + w - a * r, y + b * r], // top right, from the top edge down
    (a, b) => [x + w - b * r, y + h - a * r], // bottom right
    (a, b) => [x + a * r, y + h - b * r], // bottom left
    (a, b) => [x + b * r, y + a * r], // top left
  ];
  const parts = corners.map((at, i) => {
    const p = CORNER.map(([a, b]) => at(a, b).map(n).join(" "));
    return `${i ? "L" : "M"}${p[0]}C${p[1]} ${p[2]} ${p[3]}C${p[4]} ${p[5]} ${p[6]}C${p[7]} ${p[8]} ${p[9]}`;
  });
  return `${parts.join("")}Z`;
}

/** One line of the chat: the tool the agent calls, its ring while running, its tick when done. */
const step = (n: number, y: number, tool: string): string => `<g id="h-step${n}">
<rect x="390" y="${y}" width="150" height="38" rx="12" fill="var(--glass-raised)"/>
<circle id="h-wait${n}" cx="409" cy="${y + 19}" r="7" fill="none" stroke="var(--muted)" stroke-width="3" opacity="0"/>
<path id="h-tick${n}" d="M402 ${y + 19}l5 6 10-12" pathLength="1" stroke-dasharray="1" fill="none" stroke="var(--primary)" stroke-width="3.5" stroke-linejoin="round"/>
<text x="428" y="${y + 25}" font-size="17" font-family="ui-monospace, Menlo, Consolas, monospace" fill="var(--text)">${tool}</text>
</g>`;

const tile = (x: number, y: number, w: number, h: number): string => `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="10"/>`;
const grid = [106, 206].flatMap((y) => [34, 148, 262].map((x) => tile(x, y + 24, 108, 60))).join("");
const tower = (x: number, i: number): string => {
  const h = 46 + ((i * 37) % 5) * 13;
  return `M${x} 300v-${h}h30v${h}z`;
};
/** A question of two lines, and the agent's answer, in the chats after the first. */
const ask = (id: string, line1: string, line2: string): string => `<g id="h-${id}">
<rect x="390" y="64" width="150" height="66" rx="20" fill="var(--primary)"/>
<text font-size="18" font-weight="500" fill="var(--on-primary)"><tspan x="406" y="92">${line1}</tspan><tspan x="406" y="115">${line2}</tspan></text>
</g>`;
const answer = (id: string, y: number, text: string): string => `<text id="h-${id}" x="394" y="${y}" font-size="18" font-weight="500" fill="var(--text)">${text}</text>`;

/** A settings page: its title, then rows of name and value. */
const settings = (title: string, rows: [string, string][]): string => `<text x="36" y="116" font-size="20" font-weight="600" fill="var(--text)">${title}</text>
${rows.map(([name, value], i) => `<rect x="34" y="${130 + i * 40}" width="322" height="34" rx="10" fill="var(--glass-raised)"/>
<text x="50" y="${153 + i * 40}" font-size="17" fill="var(--text)">${name}</text><text x="342" y="${153 + i * 40}" text-anchor="end" font-size="17" fill="var(--text)">${value}</text>`).join("\n")}`;

const SKYLINE = Array.from({ length: 13 }, (_, i) => tower(12 + i * 34, i)).join("");
/** Rain: 3 repeats of 12 drops, 12 px apart. The loop slides it one repeat (144 px, see HERO_SCRIPT), so each drop's place
 *  depends only on its slot in the repeat: the last frame matches the first and the loop has no jump. */
const RAIN = Array.from({ length: 36 }, (_, i) => `M${20 + (((i % 12) * 67) % 370)} ${-134 + i * 12}l-4 14`).join("");

export const HERO_SCENE = `<div class="hero-scene">
<svg class="hero-art" viewBox="0 0 560 440" aria-hidden="true">
<defs>
<linearGradient id="art-edge" x2="0" y2="1"><stop stop-color="var(--glass-edge)"/><stop offset="1" stop-color="var(--glass-edge-low)"/></linearGradient>
<clipPath id="art-screen"><path d="${squircle(16, 82, 372, 216, 26)}"/></clipPath>
</defs>
<rect x="137" y="326" width="130" height="14" rx="7" fill="var(--primary)"/>
<path d="${squircle(3, 69, 398, 242, 38)}" fill="var(--glass)" stroke="url(#art-edge)" stroke-width="2"/>
<g clip-path="url(#art-screen)">
<rect x="16" y="82" width="372" height="216" fill="var(--surface)"/>
<g id="h-home" opacity="0">
<g fill="var(--glass-raised)">${[34, 121, 208, 295].map((x) => tile(x, 112, 76, 52)).join("")}${[34, 150, 266].map((x) => tile(x, 196, 106, 66)).join("")}</g>
<text x="159" y="143" text-anchor="middle" font-size="16" font-weight="600" fill="var(--text)">YouTube</text>
<text x="246" y="143" text-anchor="middle" font-size="16" font-weight="600" fill="var(--text)">Settings</text>
<rect id="h-app" x="31" y="109" width="82" height="58" rx="13" fill="none" stroke="var(--primary)" stroke-width="4"/>
</g>
<g id="h-results" opacity="0">
<rect x="34" y="92" width="222" height="28" rx="14" fill="var(--glass-raised)"/>
<text x="50" y="112" font-size="17" fill="var(--text)">lofi</text>
<g fill="var(--primary-container)">${grid}</g>
<rect id="h-pick" x="31" y="127" width="114" height="66" rx="13" fill="none" stroke="var(--primary)" stroke-width="4"/>
</g>
<g id="h-settings" opacity="0">
<g id="h-menu">${settings("Settings", [["Network", ""], ["Picture", ""], ["Sound", ""], ["Apps", ""]])}</g>
<g id="h-picture" opacity="0">${settings("Picture", [["Picture mode", "Movie"], ["Brightness", "50"], ["Contrast", "50"]])}</g>
<rect id="h-row" x="31" y="127" width="328" height="40" rx="13" fill="none" stroke="var(--primary)" stroke-width="4"/>
</g>
<g id="h-search" opacity="0">
<rect x="34" y="92" width="322" height="28" rx="14" fill="var(--glass-raised)"/>
<text id="h-query" x="342" y="112" text-anchor="end" font-size="17" fill="var(--text)" lang="ar">أفلام كوميدية</text>
<g id="h-films" fill="var(--primary-container)">${[34, 117, 200, 283].map((x) => tile(x, 136, 73, 108) + tile(x, 254, 73, 108)).join("")}</g>
</g>
<g id="h-player">
<rect x="16" y="82" width="372" height="216" fill="var(--primary-container)"/>
<circle cx="292" cy="134" r="20" fill="var(--glass-edge)"/>
<path id="h-skyline" d="${SKYLINE}" fill="var(--primary)" opacity=".4"/>
<path id="h-rain" d="${RAIN}" stroke="var(--on-primary-container)" stroke-width="2" opacity=".3"/>
<rect x="36" y="274" width="316" height="8" rx="4" fill="var(--surface)"/>
<rect id="h-time" x="36" y="274" width="150" height="8" rx="4" fill="var(--on-primary-container)"/>
</g>
<g id="h-volume">
<rect x="32" y="104" width="34" height="146" rx="17" fill="var(--surface)"/>
<rect x="45" y="120" width="8" height="114" rx="4" fill="var(--outline)"/>
<rect id="h-level" x="45" y="196" width="8" height="38" rx="4" fill="var(--primary)"/>
</g>
</g>
<path d="${squircle(373, 21, 184, 398, 44)}" fill="var(--surface)" stroke="url(#art-edge)" stroke-width="2"/>
<rect x="435" y="36" width="60" height="8" rx="4" fill="var(--outline)"/>
<g id="h-chat1">
<g id="h-ask1">
<rect x="390" y="64" width="150" height="66" rx="20" fill="var(--primary)"/>
<text font-size="18" font-weight="500" fill="var(--on-primary)"><tspan x="406" y="92">Open YouTube</tspan><tspan x="406" y="115">and play lofi</tspan></text>
</g>
${step(1, 144, "tv_launch")}
${step(2, 190, "tv_select")}
<g id="h-ask2">
<rect x="404" y="250" width="136" height="42" rx="20" fill="var(--primary)"/>
<text x="472" y="277" text-anchor="middle" font-size="18" font-weight="500" fill="var(--on-primary)">Turn it down</text>
</g>
${step(3, 306, "tv_volume")}
</g>
<g id="h-chat2" opacity="0">
${ask("ask3", "Which picture", "mode is on?")}
${step(4, 144, "tv_launch")}
${step(5, 190, "tv_select")}
${answer("answer1", 258, "It’s on Movie.")}
</g>
<g id="h-chat3" opacity="0">
${ask("ask4", "Find comedies", "in Arabic")}
${step(6, 144, "tv_type")}
${answer("answer2", 212, "Here you go.")}
</g>
<rect x="387" y="368" width="156" height="36" rx="18" fill="var(--glass-raised)"/>
<rect x="390" y="371" width="70" height="30" rx="15" fill="var(--primary-container)"/>
<g font-size="16" font-weight="500" text-anchor="middle"><text x="425" y="392" fill="var(--on-primary-container)">Claude</text><text x="500" y="392" fill="var(--muted)">ChatGPT</text></g>
</svg>
<button type="button" class="btn" id="h-toggle" aria-label="Pause animation" hidden>Pause</button>
</div>`;

/** Web Animations API, not CSS: one clock for every part, so pausing holds the whole scene. Times in seconds. */
export const HERO_SCRIPT = `
"use strict";
(function () {
  const toggle = document.getElementById("h-toggle");
  if (!toggle || !toggle.animate) return;
  const LENGTH = 32, STILL = 10;
  let end = 13; // of the request being told
  const all = [];
  const at = (t) => Math.round(t * 1000) / (LENGTH * 1000); // whole ms: 2.3 + .12 must not land after 2.42
  const play = (id, frames, seconds, easing) => {
    const a = document.getElementById("h-" + id).animate(frames, { duration: seconds * 1000, iterations: Infinity, easing: easing || "linear" });
    a.pause();
    all.push(a);
  };
  // One property over the whole loop: its first value, then moves of [start, seconds, value].
  const track = (id, prop, value, ...moves) => {
    const frames = [{ offset: 0, [prop]: value }];
    for (const [start, seconds, next] of moves) {
      frames.push({ offset: at(start), [prop]: value, easing: "cubic-bezier(.3, 0, .2, 1)" }, { offset: at(start + seconds), [prop]: next });
      value = next;
    }
    frames.push({ offset: 1, [prop]: value });
    play(id, frames, LENGTH);
  };
  const show = (id, from, to) => track(id, "opacity", 0, [from, .3, 1], [to, .4, 0]);
  const say = (id, from) => {
    show(id, from, end);
    track(id, "transform", "translateY(14px)", [from, .35, "none"]);
  };
  const run = (n, from, done) => {
    say("step" + n, from);
    track("wait" + n, "opacity", 1, [done, .15, 0]);
    track("tick" + n, "strokeDashoffset", 1, [done, .3, 0]);
  };

  say("ask1", .6);
  run(1, 1.4, 2.6);
  track("home", "opacity", 1, [2.6, .35, 0], [13, .4, 1], [16.4, .35, 0], [22.8, .4, 1], [25.3, .35, 0], [31, .4, 1]);
  track("app", "transform", "none", [1.8, .3, "translateX(87px)"], [2.3, .12, "translateX(87px) scale(.92)"], [2.42, .15, "translateX(87px)"], [6, .1, "none"],
    [15.6, .4, "translateX(174px)"], [16.1, .12, "translateX(174px) scale(.92)"], [16.22, .15, "translateX(174px)"], [18, .1, "none"]);
  show("results", 2.6, 4.9);
  run(2, 3.1, 4.8);
  track("pick", "transform", "none", [3.5, .3, "translateX(114px)"], [4, .3, "translate(114px, 100px)"], [4.5, .12, "translate(114px, 100px) scale(.92)"], [4.62, .15, "translate(114px, 100px)"]);
  show("player", 4.8, end);
  track("time", "transform", "scaleX(.06)", [5, 8, "scaleX(1)"]);
  play("rain", [{ transform: "none" }, { transform: "translateY(144px)" }], 1.4);
  say("ask2", 7.2);
  run(3, 8, 9.4);
  show("volume", 8.3, 11);
  track("level", "transform", "scaleY(2.6)", [8.7, .7, "scaleY(1)"]);

  end = 22.8;
  show("chat2", 14, end);
  say("ask3", 14.2);
  run(4, 15, 16.4);
  show("settings", 16.4, end);
  run(5, 16.9, 19);
  track("row", "transform", "none", [17.3, .3, "translateY(40px)"], [18, .12, "translateY(40px) scale(.97)"], [18.12, .15, "translateY(40px)"], [18.4, .3, "none"]);
  track("menu", "opacity", 1, [18.3, .3, 0], [24, .1, 1]);
  show("picture", 18.4, 24);
  say("answer1", 19.5);

  end = 31;
  show("chat3", 23.5, end);
  say("ask4", 23.7);
  run(6, 24.6, 26.5);
  show("search", 25.3, end);
  show("query", 25.8, end);
  say("films", 26.6);
  say("answer2", 27.3);

  let wanted = !matchMedia("(prefers-reduced-motion: reduce)").matches, seen = false;
  const update = () => {
    for (const a of all) wanted && seen ? a.play() : a.pause();
    toggle.textContent = wanted ? "Pause" : "Play";
    toggle.setAttribute("aria-label", toggle.textContent + " animation");
  };
  if (!wanted) for (const a of all) a.currentTime = STILL * 1000;
  toggle.addEventListener("click", () => { wanted = !wanted; update(); });
  new IntersectionObserver(([e]) => { seen = e.isIntersecting; update(); }).observe(toggle.parentElement);
  toggle.hidden = false;
  update();
})();
`;
