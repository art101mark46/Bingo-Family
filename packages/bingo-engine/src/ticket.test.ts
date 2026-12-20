import { describe, expect, it } from "vitest";
import { generateTicket, isValidTicket } from "./ticket.js";

describe("90-ball tickets", () => {
  it("generates valid tickets", () => {
    for (let index = 0; index < 500; index += 1) {
      expect(isValidTicket(generateTicket(`ticket-${index}`))).toBe(true);
    }
  });

  it("contains fifteen unique numbers and five per row", () => {
    const ticket = generateTicket("sample");
    const values = ticket.rows.flat().filter((value): value is number => value !== null);
    expect(values).toHaveLength(15);
    expect(new Set(values).size).toBe(15);
    for (const row of ticket.rows) {
      expect(row.filter((value) => value !== null)).toHaveLength(5);
    }
  });
});
