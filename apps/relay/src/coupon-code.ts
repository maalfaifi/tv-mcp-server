// Coupon codes: how they look, are read back and are hashed. Shared by the Worker and scripts/coupons.mjs, which Node
// runs directly, hence the `.ts` import.
import { randomString, sha256Hex, USER_CODE_ALPHABET } from "./util.ts";

const LENGTH = 12;

/** A new code, `PRO-XXXX-XXXX-XXXX` (about 52 random bits). */
export function newCouponCode(): string {
  return `PRO-${randomString(USER_CODE_ALPHABET, LENGTH).match(/.{4}/g)!.join("-")}`;
}

/** The stored hash of a typed code; case, dashes, spaces and the `PRO` prefix are optional. Null = not a code. */
export async function couponCodeHash(raw: unknown): Promise<string | null> {
  if (typeof raw !== "string") return null;
  // No ambiguity: the alphabet has no O, so a code's own characters never start with PRO.
  const code = raw.toUpperCase().replace(/[\s-]/g, "").replace(/^PRO/, "");
  return code.length === LENGTH && [...code].every((c) => USER_CODE_ALPHABET.includes(c)) ? sha256Hex(code) : null;
}
