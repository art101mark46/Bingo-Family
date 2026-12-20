import type { BingoTicket } from "./types.js";

export const MIN_NUMBER = 1;
export const MAX_NUMBER = 90;

export function columnForNumber(number: number): number {
  if (!Number.isInteger(number) || number < MIN_NUMBER || number > MAX_NUMBER) {
    throw new RangeError("Bingo numbers must be integers from 1 to 90.");
  }
  return Math.min(8, Math.floor((number - 1) / 10));
}

export function isValidTicket(ticket: BingoTicket): boolean {
  if (!ticket.id || ticket.rows.length !== 3) return false;
  const allNumbers: number[] = [];
  const columnCounts = Array<number>(9).fill(0);

  for (const row of ticket.rows) {
    if (row.length !== 9 || row.filter((value) => value !== null).length !== 5) return false;
    for (let column = 0; column < 9; column += 1) {
      const value = row[column];
      if (value === null || value === undefined) continue;
      if (!Number.isInteger(value) || value < 1 || value > 90 || columnForNumber(value) !== column) return false;
      columnCounts[column] = (columnCounts[column] ?? 0) + 1;
      allNumbers.push(value);
    }
  }

  if (allNumbers.length !== 15 || new Set(allNumbers).size !== 15) return false;
  if (columnCounts.some((count) => count < 1 || count > 2)) return false;
  for (let column = 0; column < 9; column += 1) {
    const values = ticket.rows.map((row) => row[column]).filter((v): v is number => v !== null);
    if (values.length === 2 && values[0]! >= values[1]!) return false;
  }
  return true;
}

export function generateTicket(id = makeId()): BingoTicket {
  // Choose six columns with two entries and three with one entry.
  const doubled = new Set(shuffle(Array.from({ length: 9 }, (_, i) => i)).slice(0, 6));
  const rowColumns: number[][] = [[], [], []];
  const columnRows: number[][] = Array.from({ length: 9 }, () => []);

  // Backtracking assigns every column's one/two cells to rows, exactly five per row.
  const order = shuffle(Array.from({ length: 9 }, (_, i) => i)).sort(
    (a, b) => Number(doubled.has(b)) - Number(doubled.has(a)),
  );
  const assign = (position: number): boolean => {
    if (position === order.length) return rowColumns.every((row) => row.length === 5);
    const column = order[position]!;
    const needed = doubled.has(column) ? 2 : 1;
    const candidates = shuffle([0, 1, 2]);
    const choose = (start: number, selected: number[]): boolean => {
      if (selected.length === needed) {
        for (const row of selected) {
          rowColumns[row]!.push(column);
          columnRows[column]!.push(row);
        }
        if (assign(position + 1)) return true;
        for (const row of selected) {
          rowColumns[row]!.pop();
          columnRows[column]!.pop();
        }
        return false;
      }
      for (let i = start; i < candidates.length; i += 1) {
        const row = candidates[i]!;
        if (rowColumns[row]!.length >= 5) continue;
        if (choose(i + 1, [...selected, row])) return true;
      }
      return false;
    };
    return choose(0, []);
  };
  if (!assign(0)) return generateTicket(id);

  const rows = Array.from({ length: 3 }, () => Array<number | null>(9).fill(null));
  for (let column = 0; column < 9; column += 1) {
    const start = column === 0 ? 1 : column * 10;
    const end = column === 8 ? 90 : column * 10 + 9;
    const values = shuffle(Array.from({ length: end - start + 1 }, (_, i) => start + i))
      .slice(0, columnRows[column]!.length)
      .sort((a, b) => a - b);
    columnRows[column]!.sort((a, b) => a - b).forEach((row, index) => { rows[row]![column] = values[index]!; });
  }

  const ticket: BingoTicket = { id, rows: rows as unknown as BingoTicket["rows"] };
  return isValidTicket(ticket) ? ticket : generateTicket(id);
}

function shuffle<T>(items: readonly T[]): T[] {
  const result = [...items];
  for (let i = result.length - 1; i > 0; i -= 1) {
    const j = Math.floor(Math.random() * (i + 1));
    [result[i], result[j]] = [result[j]!, result[i]!];
  }
  return result;
}

function makeId(): string {
  return globalThis.crypto?.randomUUID?.() ?? `ticket-${Math.random().toString(36).slice(2)}`;
}
