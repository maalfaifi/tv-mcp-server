// The TV contract as bundled at build time (protocol/bundle.py).
import rawBundle from "./generated/tools.json";
import type { Json } from "./tool-result";

export const bundle = rawBundle as unknown as {
  contract_version: string;
  instructions: string;
  tools: (Json & { name: string; inputSchema: Json })[];
};

export const CONTRACT_VERSION: string = bundle.contract_version;

export const TV_TOOL_NAMES: ReadonlySet<string> = new Set(bundle.tools.map((t) => t.name));
