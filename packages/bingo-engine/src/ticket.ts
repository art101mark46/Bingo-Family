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
    if (row.length !== 9) return false;
    const rowNumbers = row.filter((value): value is number => value !== null);
    if (rowNumbers.length !== 5) return false;

    for (let column = 0; column < 9; column += 1) {
      const value = row[column];
      if (value === null || value === undefined) continue;
      if (!Number.isInteger(value) || value < 1 || value > 90) return false;
      if (columnForNumber(value) !== column) return false;
      columnCounts[column] = (columnCounts[column] ?? 0) + 1;
      allNumbers.push(value);
    }
  }

  if (allNumbers.length !== 15 || new Set(allNumbers).size !== 15) return false;
  if (columnCounts.some((count) => count < 1 || count > 2)) return false;

  for (let column = 0; column < 9; column += 1) {
    const values = ticket.rows
      .map((row) => row[column])
      .filter((value): value is number => value !== null);
    if (values.length === 2 && values[0]! >= values[1]!) return false;
  }

  return true;
}

export function generateTicket(id = crypto.randomUUID()): BingoTicket {
  // Select a valid 15-number distribution: each row has five numbers and
  // every column has one or two numbers across the three rows.
  const columns = Array.from({ length: 9 }, (_, column) => column);
  const rowColumns: number[][] = [[], [], []];
  const counts = Array<number>(9).fill(0);

  // Randomly distribute 15 cells while respecting 1-2 cells per column
  // and exactly five cells per row.
  const shuffledColumns = shuffle(columns);
  for (const column of shuffledColumns) {
    const eligibleRows = shuffle([0, 1, 2]).filter(
      (row) => rowColumns[row]!.length < 5 && (counts[column] ?? 0) < 2,
    );
    const row = eligibleRows[0];
    if (row !== undefined) {
      rowColumns[row]!.push(column);
      counts[column] = (counts[column] ?? 0) + 1;
    }
  }

  // Fill the remaining six cells, favouring columns still containing one cell.
  while (rowColumns.some((row) => row.length < 5)) {
    const row = rowColumns.findIndex((columnsForRow) => columnsForRow.length < 5);
    const eligible = shuffle(columns).filter(
      (column) => (counts[column] ?? 0) < 2 && !rowColumns[row]!.includes(column),
    );
    const column = eligible[0];
    if (column === undefined) throw new Error("Unable to generate a valid ticket.");
    rowColumns[row]!.push(column);
    counts[column] = (counts[column] ?? 0) + 1;
  }

  const rows = rowColumns.map((selectedColumns) => {
    const row: (number | null)[] = Array(9).fill(null);
    for (const column of selectedColumns) {
      const start = column === 0 ? 1 : column * 10;
      const end = column === 8 ? 90 : column * 10 + 9;
      const used = new Set<number>();
      for (const otherRow of rowColumns) {
        if (otherRow.includes(column)) {
          const index = rowColumns.indexOf(otherRow);
          const existing = (rowsPlaceholder[index] as (number | null)[] | undefined)?.[column];
          if (typeof existing === "number") used.add(existing);
        }
      }
      const candidates = shuffle(Array.from({ length: end - start + 1 }, (_, i) => start + i))
        .filter((number) => !used.has(number));
      row[column] = candidates[0]!;
    }
    return row;
  });

  // Sort values top-to-bottom within each column.
  for (let column = 0; column < 9; column += 1) {
    const occupied = rows
      .map((row, index) => ({ index, value: row[column] }))
      .filter((entry): entry is { index: number; value: number } => typeof entry.value === "number")
      .sort((a, b) => a.value - b.value);
    occupied.forEach((entry, index) => {
      rows[entry.index]![column] = entry.value;
    });
  }

  const ticket: BingoTicket = {
    id,
    rows: rows as unknown as BingoTicket["rows"],
  };
  if (!isValidTicket(ticket)) return generateTicket(id);
  return ticket;
}

function shuffle<T>(items: readonly T[]): T[] {
  const result = [...items];
  for (let index = result.length - 1; index > 0; index -= 1) {
    const swapIndex = Math.floor(Math.random() * (index + 1));
    [result[index], result[swapIndex]] = [result[swapIndex]!, result[index]!];
  }
  return result;
}

// Mutable construction scratch space is local to generateTicket.
const rowsPlaceholder: (number | null)[][] = [];
