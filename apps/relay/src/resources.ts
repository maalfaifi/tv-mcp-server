// The relay's MCP resources: the cards AI apps draw for its tools (MCP Apps, `ui://`). The TV serves none.
import { DETAILS_CARD_URI, IMAGE_ORIGINS } from "./details-tool";
import { DETAILS_CARD } from "./pages/details-card";
import type { Json } from "./tool-result";

const DETAILS_RESOURCE = {
  uri: DETAILS_CARD_URI,
  name: "details_card",
  title: "Details card",
  description: "Draws the result of show_details.",
  mimeType: "text/html;profile=mcp-app",
  // The card draws its own edge.
  _meta: { ui: { csp: { resourceDomains: IMAGE_ORIGINS }, prefersBorder: false } },
};

export const RESOURCES: Json[] = [DETAILS_RESOURCE];

/** The `contents` of `resources/read`; null = no such resource. */
export function readResource(uri: unknown): Json[] | null {
  if (uri !== DETAILS_RESOURCE.uri) return null;
  const { mimeType, _meta } = DETAILS_RESOURCE;
  return [{ uri, mimeType, text: DETAILS_CARD, _meta }];
}
