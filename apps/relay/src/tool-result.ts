// The shape of the tool results the relay writes itself.

export type Json = Record<string, unknown>;

/**
 * A tool error result in the contract's ErrorResult shape (protocol/README.md section 10.1). `committed`: something may
 * have been done on the TV.
 */
export function toolError(code: string, message: string, details?: Json, { retryable = false, committed = false } = {}): Json {
  const error: Json = { code, message, retryable, committed };
  if (details) error.details = details;
  return { content: [{ type: "text", text: message }], structuredContent: { error }, isError: true };
}
