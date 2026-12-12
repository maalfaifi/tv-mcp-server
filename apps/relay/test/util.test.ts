import { describe, expect, it } from "vitest";
import { clientIp } from "../src/util";

const ip = (value?: string) => clientIp(new Request("https://relay.test/", { headers: value ? { "CF-Connecting-IP": value } : {} }));

describe("clientIp", () => {
  it("keeps IPv4 whole", () => {
    expect(ip("203.0.113.9")).toBe("203.0.113.9");
    expect(ip()).toBe("unknown");
  });

  it("groups IPv6 by /64, however it is written", () => {
    expect(ip("2001:db8:1:2:3:4:5:6")).toBe("2001:db8:1:2::/64");
    expect(ip("2001:0DB8:0001:0002::9")).toBe("2001:db8:1:2::/64");
    expect(ip("2001:db8::1")).toBe("2001:db8:0:0::/64");
    expect(ip("2001:db8:1:3::9")).not.toBe(ip("2001:db8:1:2::9"));
  });
});
