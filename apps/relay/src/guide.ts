// The model guide as the relay serves it: protocol/guide.md, which the TV also serves on the LAN (no run_script there),
// with the relay's sections before the details. Some clients cut instructions at 2,048 characters (Claude Code does so
// for claude.ai connectors), so the essentials, everything before the details, must fit in that.
import { bundle } from "./contract";

const RELAY_SECTIONS = `## Scripts
- 3+ predictable steps in an app the TV can read: one \`tv_run_script\`. Not for a screen you must judge, opaque
  apps, MovieBoxPro or what needs the user's yes.
- Unknown app: learn its labels (in the TV's language) with single calls first. In the script, find elements by label,
  not a remembered ref; one missing: return what is there.
- \`needs-confirmation\` or \`blind-press\` ends the run: ask the user or use single calls.

## Through the relay
- Text cut short? \`tv_guide\` has it all.
- \`tv\`: a name from \`tv_list_tvs\`; omit it with one TV.
- \`tv-offline\`: TV off, asleep or unreachable; tell the user, do not keep retrying.
- \`plan-limit\`: no free calls left today: stop and pass the message on.`;

/** Where guide.md goes from the essentials to the details. */
const DETAILS = "\n\n## Seeing\n";

function relayGuide(guide: string): string {
  const [essentials, details] = guide.split(DETAILS);
  if (details === undefined) throw new Error("guide.md has no Seeing section");
  return `${essentials}\n\n${RELAY_SECTIONS}${DETAILS}${details}`;
}

export const INSTRUCTIONS = relayGuide(bundle.instructions);
