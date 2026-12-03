/**
 * Spring serializes Java long paise fields as JSON integers. Values above
 * Number.MAX_SAFE_INTEGER must be captured as decimal strings before JSON.parse.
 * Rewriting uses a JSON-aware scan so string contents are never modified.
 */

export const SPRING_PAISE_JSON_FIELDS = new Set([
  "balancePaise",
  "totalBalancePaise",
  "amountPaise",
  "debitPaise",
  "creditPaise",
  "netPrimaryPaiseMovement",
]);

const INTEGER_TOKEN = /^-?(?:0|[1-9]\d*)$/;

function skipWhitespace(text: string, index: number): number {
  let i = index;
  while (i < text.length && /\s/.test(text[i]!)) {
    i++;
  }
  return i;
}

function readJsonStringEnd(text: string, start: number): number {
  if (text[start] !== '"') {
    throw new SyntaxError("Expected string");
  }
  let i = start + 1;
  while (i < text.length) {
    const ch = text[i]!;
    if (ch === '"') {
      return i + 1;
    }
    if (ch === "\\") {
      i++;
      if (i >= text.length) {
        throw new SyntaxError("Unterminated string escape");
      }
      if (text[i] === "u") {
        i += 5;
        if (i > text.length) {
          throw new SyntaxError("Invalid Unicode escape");
        }
        continue;
      }
      i++;
      continue;
    }
    i++;
  }
  throw new SyntaxError("Unterminated string");
}

function readIntegerTokenEnd(text: string, start: number): number {
  let i = start;
  if (text[i] === "-") {
    i++;
  }
  if (i >= text.length || text[i]! < "0" || text[i]! > "9") {
    return start;
  }
  if (text[i] === "0") {
    i++;
    while (i < text.length && text[i]! >= "0" && text[i]! <= "9") {
      i++;
    }
    return i;
  }
  while (i < text.length && text[i]! >= "0" && text[i]! <= "9") {
    i++;
  }
  return i;
}

function isIntegerValueToken(token: string): boolean {
  return INTEGER_TOKEN.test(token);
}

/**
 * Quotes JSON integer values for known paise keys only (never inside strings).
 */
export function transformPaiseIntegerFields(text: string): string {
  const out: string[] = [];
  let i = 0;

  while (i < text.length) {
    const ch = text[i]!;
    if (ch === '"') {
      const strStart = i;
      i = readJsonStringEnd(text, i);
      const strLiteral = text.slice(strStart, i);
      out.push(strLiteral);

      const afterString = i;
      const colonAt = skipWhitespace(text, afterString);
      if (colonAt < text.length && text[colonAt] === ":") {
        const key = JSON.parse(strLiteral) as string;
        out.push(text.slice(afterString, colonAt + 1));
        let cursor = colonAt + 1;
        const valueWsStart = cursor;
        cursor = skipWhitespace(text, cursor);

        if (SPRING_PAISE_JSON_FIELDS.has(key)) {
          const intEnd = readIntegerTokenEnd(text, cursor);
          const token = text.slice(cursor, intEnd);
          if (intEnd > cursor && isIntegerValueToken(token)) {
            out.push(text.slice(valueWsStart, cursor));
            out.push(`"${token}"`);
            i = intEnd;
            continue;
          }
        }
        i = colonAt + 1;
        continue;
      }
      continue;
    }
    out.push(ch);
    i++;
  }
  return out.join("");
}

/**
 * Parses Spring financial JSON without losing integer precision on paise fields.
 */
export function parseSpringJsonLossless(text: string): unknown {
  const transformed = transformPaiseIntegerFields(text);
  return JSON.parse(transformed) as unknown;
}