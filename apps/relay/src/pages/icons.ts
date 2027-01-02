// Our mark and line icons, drawn for the site and the details card (24 px grid, 1.75 px round strokes). All decorative: text says the same.
import { MARK_COLOURS } from "../generated/tokens";

const PATHS = {
  ai: '<path d="M6 4.5h12a3 3 0 0 1 3 3v6a3 3 0 0 1-3 3h-5.5L8 20.5v-4H6a3 3 0 0 1-3-3v-6a3 3 0 0 1 3-3z"/><path d="M8.5 10.5h7"/>',
  alert: '<path d="M12 4 2.8 19.5h18.4z"/><path d="M12 10v4M12 16.8v.01"/>',
  check: '<circle cx="12" cy="12" r="9"/><path d="m8 12.4 2.7 2.7 5.3-5.6"/>',
  copy: '<rect x="9" y="9" width="11" height="11" rx="3"/><path d="M5.6 15A2.5 2.5 0 0 1 4 12.7V6.5A2.5 2.5 0 0 1 6.5 4h6.2A2.5 2.5 0 0 1 15 5.6"/>',
  download: '<path d="M12 4v11M7.5 10.5 12 15l4.5-4.5M5 20h14"/>',
  eye: '<path d="M2.5 12C5 7.7 8.2 5.5 12 5.5s7 2.2 9.5 6.5c-2.5 4.3-5.7 6.5-9.5 6.5S5 16.3 2.5 12z"/><circle cx="12" cy="12" r="3"/>',
  gauge: '<path d="M5 18a9 9 0 1 1 14 0M12 13l3.5-4.5"/><circle cx="12" cy="13" r="1"/>',
  film: '<rect x="3" y="4.5" width="18" height="15" rx="3"/><path d="M8 4.5v15M16 4.5v15M3 9.5h5M3 14.5h5M16 9.5h5M16 14.5h5"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8v.01"/>',
  keyboard: '<rect x="2.5" y="6" width="19" height="12" rx="3"/><path d="M6.5 10h.01M10.2 10h.01M13.8 10h.01M17.5 10h.01M8 14h8"/>',
  live: '<circle cx="12" cy="12" r="1.5"/><path d="M8.5 15.5a5 5 0 0 1 0-7M15.5 8.5a5 5 0 0 1 0 7M5.6 18.4a9 9 0 0 1 0-12.8M18.4 5.6a9 9 0 0 1 0 12.8"/>',
  music: '<circle cx="7" cy="17.5" r="2.5"/><circle cx="17" cy="15.5" r="2.5"/><path d="M9.5 17.5v-11l10-2v11"/>',
  offline: '<circle cx="12" cy="12" r="9"/><path d="M6 18 18 6"/>',
  open: '<path d="M14 4.5h5.5V10M19.5 4.5 11 13M10 5H7.5A2.5 2.5 0 0 0 5 7.5v9A2.5 2.5 0 0 0 7.5 19h9a2.5 2.5 0 0 0 2.5-2.5V14"/>',
  play: '<circle cx="12" cy="12" r="9"/><path d="M10 8.5v7l5.5-3.5z"/>',
  plug: '<path d="M9 3v5M15 3v5M6.5 8h11v3a5.5 5.5 0 0 1-11 0zM12 16.5V21"/>',
  remote: '<rect x="7.5" y="2.5" width="9" height="19" rx="4"/><circle cx="12" cy="8" r="2"/><path d="M12 13.5v.01M12 17v.01"/>',
  shield: '<path d="m12 3 7.5 3v5.5c0 4.5-3 7.8-7.5 9.5-4.5-1.7-7.5-5-7.5-9.5V6z"/>',
  tv: '<rect x="3" y="5" width="18" height="12" rx="3"/><path d="M9 20.5h6"/>',
  volume: '<path d="M4 9.5v5h3.5l4.5 4v-13l-4.5 4zM15.5 9a4.5 4.5 0 0 1 0 6M18 6.5a8 8 0 0 1 0 11"/>',
} as const;

export type IconName = keyof typeof PATHS;

export const icon = (name: IconName): string => `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">${PATHS[name]}</svg>`;

/** What a stylesheet needs to draw them. */
export const ICON_CSS = ".icon { flex: none; width: 24px; height: 24px; fill: none; stroke: currentColor; stroke-width: 1.75; stroke-linecap: round; stroke-linejoin: round; }";

/** A TV with three dots on its screen, on a stand. The TV app draws the same one. */
const mark = (body: string, dots: string): string =>
  `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48" aria-hidden="true"><rect x="4" y="7" width="40" height="29" rx="9" fill="${body}"/><g fill="${dots}"><circle cx="15" cy="21.5" r="3"/><circle cx="24" cy="21.5" r="3"/><circle cx="33" cy="21.5" r="3"/></g><rect x="16" y="39" width="16" height="4" rx="2" fill="${body}"/></svg>`;

export const MARK = mark("var(--primary)", "var(--on-primary)");
/** The light theme's colours: readable on light and dark tabs. */
export const FAVICON = `data:image/svg+xml,${encodeURIComponent(mark(MARK_COLOURS.body, MARK_COLOURS.dots))}`;
