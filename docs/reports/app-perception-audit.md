# App perception audit (Xiaomi MiTV, Android 10, Google TV)

2026-12-06. What real TV apps expose. Per app: opened, UI tree dumped, screenshot, DOWN once, dumped again. Nothing selected.

| App | UI tree | Screenshot | Agent can rely on |
|---|---|---|---|
| Google TV launcher | Excellent: all labeled, focus tracked | Works | Tree + navigator |
| Settings | Good: labeled, focus tracked | Works | Tree + navigator |
| Xiaomi TV+ (live TV) | Good: channel overlay labeled (number, show, time) | **Black** while video plays | Tree only during playback |
| MovieBoxPro / HK TV+ | Partial: tabs, episodes labeled; ~60% of cards not | Works | Tree + screenshot |
| YouTube | **Opaque**: ~10 unlabeled views, one fake "focused" full-screen view | Works | Screenshot + D-pad |
| YouTube Music | **Opaque** (runs inside YouTube app) | Works | Screenshot + D-pad |
| Prime Video | **Opaque** | Works (blank while loading) | Screenshot + D-pad |
| Netflix | **Blind**: one empty frame | **Blocked**: `screencap` returns 0 bytes | Deep links, blind keys |

## Findings

1. YouTube, YouTube Music, Prime Video are web-rendered: no labels. Model reads focus from screenshot. "Open YouTube Music
   and focus Search" worked in 5 steps on screenshots alone. Small highlights (mic button) sometimes misread.
2. Netflix blocks capture (secure window): agent blind.
3. Live video black in screenshots; overlays still in tree.
4. YouTube, Netflix preinstalled: `pm list packages -3` misses them.
5. `uiautomator` dump: 2–3 s in every app.
6. YouTube opens on account picker: user's call.

Removed Python prototype got fixes from this: list system apps too, refuse uninstalled packages, warn on unlabeled or
blocked screens, don't guess package names, more tokens for GLM's hidden reasoning, log invalid replies.

## Open

Netflix deep links (`nflx://`, `https://www.netflix.com/title/<id>`) may be only reliable way in. Server allows both;
opening a title not recorded here.

## 2026-12-06: with the server's AccessibilityService enabled

Question: do web-rendered apps build a richer tree while an accessibility service is active? **No.** Read through server's own
service (`typeAllMask` events, `flagReportViewIds`, `flagRetrieveInteractiveWindows`, `flagIncludeNotImportantViews`,
`canRetrieveWindowContent`), not `uiautomator`. Nothing selected; account and profile pickers untouched.

| App | Nodes (visible) | Focusable | Labeled focusable | Focus in tree | `perception.tree` |
|---|---|---|---|---|---|
| Google TV launcher (reference) | 101 (89) | 28 | 28 | Yes, real tab/card | good |
| Settings (reference) | 50 (50) | 8 | 8 | Yes (non-focusable title also reports focused) | good |
| YouTube home | 16 (16) | 10 | 0 | Fake full-screen `View` only | opaque |
| YouTube search results (deep link) | 16 (16) | 10 | 0 | Fake full-screen `View` only | opaque |
| YouTube Music | 16 (16) | 10 | 0 | Fake `View` only | opaque |
| Prime Video | 12 (12) | 6 | 0 | Full-screen `ignite_surface` only | opaque |
| Netflix | 7 (6) | 1 | 0 | No: focused `player0` invisible | none |
| Xiaomi TV+ playing / channel overlay | 17 / 39 | 0 / 3 | 0 / 3 | — / Yes | none / good |

1. YouTube (Cobalt): one focusable `View` + fixed 3x3 grid of 10x10 px empty children, same on home and results: D-pad
   placeholder, not content. Prime Video: `ignite_surface` + five 1x1 px children. Netflix: `gibbon` surface + invisible
   focused player view.
2. Focus not readable: focused node always the fake container. Once card-sized in YouTube Music (156,243 to 684,540), later
   full-screen again: bounds unusable.
3. YouTube Music entry is a trampoline: foreground becomes `com.google.android.youtube.tv` /
   `...activity.MainActivity`.
4. Deep links work without tree: `tv_open_link https://www.youtube.com/results?search_query=lofi` → "Search results for
   lofi", ~3.4 s.
5. Not tested: whether Cobalt builds a real tree only for TalkBack. Needs TalkBack on, not approved.
6. Fast: node dump 12-150 ms on TV; `tv_snapshot` over HTTP 70-180 ms launcher, 30-110 ms YouTube/Netflix.

So: screenshots + keys + deep links for these apps. Later same day: YouTube search uses in-app keyboard with no text field,
`tv_type` can't type there; use search deep link (`protocol/guide.md`).
