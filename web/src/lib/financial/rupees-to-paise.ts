/** Java signed long maximum paise (matches server long range). */
export const MAX_PAISE = BigInt("9223372036854775807");
export const MIN_PAISE = BigInt("-9223372036854775807");

const RUPEE_PATTERN = /^-?(?:\d+|\d*\.\d+)$/;

export type RupeeParseResult =
  | { ok: true; paise: string }
  | { ok: false; error: string };

export function rupeesToPaise(rupees: string): RupeeParseResult {
  const trimmed = rupees.trim();
  if (!trimmed) {
    return { ok: false, error: "Enter an amount in rupees." };
  }
  if (!RUPEE_PATTERN.test(trimmed)) {
    return { ok: false, error: "Amount must be a valid decimal rupee value." };
  }
  if (trimmed === "-" || trimmed === ".") {
    return { ok: false, error: "Amount must be a valid decimal rupee value." };
  }

  const negative = trimmed.startsWith("-");
  const unsigned = negative ? trimmed.slice(1) : trimmed;
  const [wholeRaw, fracRaw = ""] = unsigned.split(".");
  const whole = wholeRaw === "" ? "0" : wholeRaw;
  if (fracRaw.length > 2) {
    return { ok: false, error: "Use at most two decimal places for paise." };
  }
  const frac = fracRaw.padEnd(2, "0");
  const combined = `${negative ? "-" : ""}${whole}${frac}`;
  if (!/^-?\d+$/.test(combined)) {
    return { ok: false, error: "Invalid amount." };
  }
  const paise = BigInt(combined);
  if (paise <= BigInt(0)) {
    return { ok: false, error: "Amount must be greater than zero." };
  }
  if (paise < MIN_PAISE || paise > MAX_PAISE) {
    return { ok: false, error: "Amount is outside the supported range." };
  }
  return { ok: true, paise: paise.toString() };
}