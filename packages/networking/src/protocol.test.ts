import { describe, expect, it } from "vitest";
import { NETWORK_PROTOCOL_VERSION, isProtocolEnvelope } from "./protocol";

describe("network protocol", () => {
  it("exposes a stable protocol version", () => {
    expect(NETWORK_PROTOCOL_VERSION).toBe(1);
  });

  it("accepts objects with a numeric protocol version", () => {
    expect(isProtocolEnvelope({ protocolVersion: 1, event: {} })).toBe(true);
  });

  it("rejects values without a numeric protocol version", () => {
    expect(isProtocolEnvelope(null)).toBe(false);
    expect(isProtocolEnvelope("1")).toBe(false);
    expect(isProtocolEnvelope({ protocolVersion: "1" })).toBe(false);
    expect(isProtocolEnvelope({})).toBe(false);
  });
});
