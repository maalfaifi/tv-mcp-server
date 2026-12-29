// The model guide as the relay serves it: protocol/guide.md, which the TV also serves on the LAN (no run_script there),
// with the relay's lines at the end of the section they belong to and the relay's own section last.
import { bundle } from "./contract";

const ADDED_LINES: Record<string, string> = {
  Acting: `- 3+ predictable steps in an app the TV can read: one \`tv_run_script\` (faster). Not for one call, a screen you
  must judge, opaque apps, anything needing the user's yes, or MovieBoxPro (unpredictable screens).
- Unknown app: learn its labels with single calls, then script. Match labels (in the TV's language) in the newest
  snapshot, never a remembered ref. Call \`tv.snapshot()\` only if \`launch\`, \`back\` or \`select\` returned none (same
  screen): calls count. Element missing: return what is there.
- \`needs-confirmation\` or \`blind-press\` ends the run: ask the user or use single calls.`,
};

const RELAY_SECTION = `## Through the relay
- \`tv\` on any tool: a name from \`tv_list_tvs\`; omit it with one TV.
- \`tv-offline\`: TV off, asleep or offline; tell the user, do not retry in a loop.
- \`timeout\` or a dropped connection: outcome unknown, look first.
- \`contract-mismatch\`: TV app and relay need the same version.
- \`plan-limit\`: no free calls left today; stop calling TV tools and pass the message on.`;

function relayGuide(guide: string): string {
  const sections = guide.trimEnd().split("\n\n## ");
  for (const [heading, lines] of Object.entries(ADDED_LINES)) {
    const at = sections.findIndex((section) => section.startsWith(`${heading}\n`));
    if (at < 0) throw new Error(`guide.md has no section "${heading}"`);
    sections[at] += `\n${lines}`;
  }
  return `${sections.join("\n\n## ")}\n\n${RELAY_SECTION}\n`;
}

export const INSTRUCTIONS = relayGuide(bundle.instructions);
