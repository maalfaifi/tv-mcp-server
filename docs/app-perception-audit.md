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

## Changes made from this audit

- `Adb.list_tv_apps()` lists everything in the TV launcher (system apps included); `list_apps` uses it.
- `launch` refuses package names that aren't installed and returns the installed list.
- The prompt warns the model when a screen has no labeled elements, or when capture is blocked.
- The prompt tells the model not to guess package names.
- `max_tokens` raised to 4096 and `--reasoning-effort` added: GLM's hidden reasoning counted against the
  old 1024 limit and produced empty or truncated replies. `low` gives ~1.6 s replies.
- Invalid model replies are now logged.

## Open questions for the companion-app phase

- Do YouTube / Prime / Netflix expose a richer tree when a real accessibility service is enabled?
  Some web-rendered TV apps only build their accessibility tree when one is active. Testing this
  means enabling an accessibility service on the TV (a system-setting change: ask first).
- Netflix: deep links (`nflx://` / `https://www.netflix.com/title/<id>`) may be the only reliable way in.
