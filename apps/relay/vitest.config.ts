import { cloudflareTest, readD1Migrations } from "@cloudflare/vitest-plugin";
import { defineConfig } from "vitest/config";

export default defineConfig(async () => {
  const migrations = await readD1Migrations("./migrations");
  return {
    plugins: [
      cloudflareTest({
        wrangler: { configPath: "./wrangler.jsonc" },
        miniflare: {
          // PAYPAL_*: blank = not configured, whatever this machine's .dev.vars holds. Tests that sell pass their own.
          bindings: {
            TEST_MIGRATIONS: migrations,
            ALLOW_SIGNUP: "false",
            PAYPAL_ENV: "",
            PAYPAL_PLAN_MONTHLY: "",
            PAYPAL_PLAN_YEARLY: "",
            PAYPAL_CLIENT_ID: "",
            PAYPAL_CLIENT_SECRET: "",
            PAYPAL_WEBHOOK_ID: "",
            // IR remotes on, so the account page and tools can be tested (test/ir.test.ts).
            TUYA_KEY_SECRET: "test-only-tuya-sealing-key-0123456789",
          },
        },
      }),
    ],
    test: { setupFiles: ["./test/setup.ts"] },
  };
});
