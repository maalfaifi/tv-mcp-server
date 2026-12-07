# App perception audit (Xiaomi MiTV, Android 10, Google TV)

Run on 2026-12-06. Each app was opened, its UI tree dumped, a screenshot taken, DOWN pressed once,
and the tree dumped again. Nothing was selected.

| App | UI tree | Screenshot | What the agent can rely on |
|---|---|---|---|
| Google TV launcher | Excellent: every card and tile labeled, focus tracked | Works | Tree + navigator |
| Settings | Good: labeled items, focus moves tracked | Works | Tree + navigator |
| Xiaomi TV+ (live TV) | Good: channel overlay labeled (number, show, time) | **Black** while video plays | Tree only during playback |
| MovieBoxPro / HK TV+ | Partial: tabs and episode labels, ~60% of cards unlabeled | Works | Tree + screenshot |
| YouTube | **Opaque**: ~10 unlabeled views, one fake "focused" full-screen view | Works | Screenshot + D-pad only |
| YouTube Music | **Opaque** (runs inside the YouTube app) | Works | Screenshot + D-pad only |
| Prime Video | **Opaque** | Works (blank while loading) | Screenshot + D-pad only |
| Netflix | **Blind**: one empty frame | **Blocked**: `screencap` returns 0 bytes | Nothing; only deep links and blind keys |

## Findings

1. **YouTube, YouTube Music and Prime Video are web-rendered** and expose no accessibility labels to
   `uiautomator`. The navigator can't help there; the model must read focus from the screenshot.
   Tested: "Open YouTube Music and focus Search" succeeded in 5 steps on screenshots alone.
   Small highlights (e.g. the mic button) are sometimes misread.
2. **Netflix blocks capture entirely** (secure window). With ADB alone the agent is blind inside Netflix.
3. **Live video is black in screenshots**, but overlays still appear in the tree.
4. YouTube and Netflix are preinstalled system apps, so `pm list packages -3` misses them.
5. Each UI dump takes 2–3 s in every app.
6. YouTube opens on an account picker; choosing an account is the user's call (`ask_user`).

## Changes made from this audit (in the prototype)

- `Adb.list_tv_apps()` lists everything in the TV launcher (system apps included); `list_apps` uses it.
- `launch` refuses package names that aren't installed and returns the installed list.
- The prompt warns the model when a screen has no labeled elements, or when capture is blocked.
- The prompt tells the model not to guess package names.
- `max_tokens` raised to 4096 and `--reasoning-effort` added: GLM's hidden reasoning counted against the
  old 1024 limit and produced empty or truncated replies. `low` gives ~1.6 s replies.
- Invalid model replies are now logged.

## Open questions for the companion-app phase

- Do YouTube / Prime / Netflix expose a richer tree when a real accessibility service is enabled?
  **Answered 2026-12-06: no** (next section).
- Netflix: deep links (`nflx://` / `https://www.netflix.com/title/<id>`) may be the only reliable way in.
  The server allows both schemes; opening a title on this TV is not yet recorded here.

## 2026-12-06: with the server's AccessibilityService enabled

Stage 2 of the server adds its own AccessibilityService (`typeAllMask` events, `flagReportViewIds`,
`flagRetrieveInteractiveWindows`, `flagIncludeNotImportantViews`, `canRetrieveWindowContent`). Some
web-rendered TV apps only build an accessibility tree while a service is active, so each app was read again
through the service itself (the server's debug node dump and `tv_snapshot`), not through `uiautomator`.
Nothing was selected; YouTube's account choice and Netflix's profiles were not touched.

| App | Nodes (visible) | Focusable | Labeled focusable | Focus in the tree | `perception.tree` |
|---|---|---|---|---|---|
| Google TV launcher (reference) | 101 (89) | 28 | 28 | Yes, the real tab/card | good |
| Settings (reference) | 50 (50) | 8 | 8 | Yes (a non-focusable title also reports focused) | good |
| YouTube home | 16 (16) | 10 | 0 | Only a fake full-screen `View` | opaque |
| YouTube search results (deep link) | 16 (16) | 10 | 0 | Only a fake full-screen `View` | opaque |
| YouTube Music | 16 (16) | 10 | 0 | Only a fake `View` | opaque |
| Prime Video | 12 (12) | 6 | 0 | Only the full-screen `ignite_surface` | opaque |
| Netflix | 7 (6) | 1 | 0 | No: the focused `player0` is invisible | none |
| Xiaomi TV+ playing / channel overlay | 17 / 39 | 0 / 3 | 0 / 3 | — / Yes | none / good |

Findings:

1. **No change for YouTube, YouTube Music, Prime Video or Netflix.** The service sees the same structure
   `uiautomator` saw. YouTube (Cobalt) exposes one focusable `View` plus a fixed 3x3 grid of 10x10 px virtual
   children with empty text; the grid is identical on the home page and on a search-results page, so it is a
   placeholder for D-pad capture, not content. Prime Video exposes `ignite_surface` with five 1x1 px virtual
   children. Netflix exposes its `gibbon` surface and an invisible focused player view.
2. **Focus is not visible in these trees.** The focused node is always the fake container. In one YouTube Music
   dump its bounds were card-sized (156,243 to 684,540) instead of full-screen, but on a later dump with focus on
   the left navigation it was full-screen again, so its bounds are not a usable focus indicator.
3. **YouTube Music runs inside YouTube.** Its launcher entry is a trampoline: the foreground package and
   activity become `com.google.android.youtube.tv` / `...activity.MainActivity`.
4. **Deep links work without a tree.** `tv_open_link https://www.youtube.com/results?search_query=lofi` opened
   YouTube straight on "Search results for lofi" (checked with a screenshot), settling in about 3.4 s.
5. Not tested: whether Cobalt builds a real tree only for TalkBack (touch exploration / spoken feedback).
   That needs TalkBack enabled, a further settings change not approved for this stage.
6. Reading through the service is fast: a node dump takes 12-150 ms on the TV, and a full `tv_snapshot` over
   HTTP from the Mac takes 70-180 ms on the launcher and 30-110 ms in YouTube and Netflix (versus 2-3 s per
   `uiautomator` dump).

So the earlier plan stands: these apps need screenshots and keys (stage 3), plus deep links.

Later finding (live task suite run 1, 2026-12-06): YouTube's search screen uses its own in-app keyboard with no
text field, so `tv_type` cannot type there; the search deep link is the way in (`protocol/guide.md` says so).
