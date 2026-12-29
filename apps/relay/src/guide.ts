// The model guide as the relay serves it: protocol/guide.md, which the TV also serves on the LAN (no run_script there),
// with the relay's sections right after Safety. Some clients cut instructions at 2,048 characters (Claude Code does so
// for claude.ai connectors), so everything up to the end of these sections must fit in that.
import { bundle } from "./contract";

const RELAY_SECTIONS = `## Scripts
- 3+ predictable steps in an app the TV can read: one \`tv_run_script\`, faster. Not for a screen you must judge, opaque
  apps, MovieBoxPro (unpredictable) or what needs the user's yes.
- Unknown app: learn its labels (in the TV's language) with single calls first. Match labels in the newest snapshot,
  never a remembered ref.
- Call \`tv.snapshot()\` only if the last result has none: calls count. Element missing: return what is there.
- \`needs-confirmation\` or \`blind-press\` ends the run: ask the user or use single calls.

## Through the relay
- Text cut short? \`tv_guide\` returns all of it.
- \`tv\`: a name from \`tv_list_tvs\`; omit it with one TV.
- \`tv-offline\`: TV off, asleep or unreachable; tell the user, do not retry in a loop.
- \`plan-limit\`: no free calls left today; stop calling TV tools and pass the message on.`;

const AFTER_SAFETY = "\n\n## Seeing\n";

function relayGuide(guide: string): string {
  const [start, rest] = guide.split(AFTER_SAFETY);
  if (rest === undefined) throw new Error("guide.md has no Seeing section after Safety");
  return `${start}\n\n${RELAY_SECTIONS}${AFTER_SAFETY}${rest}`;
}

export const INSTRUCTIONS = relayGuide(bundle.instructions);
