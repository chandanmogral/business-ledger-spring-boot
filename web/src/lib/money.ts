/** Paise amounts are integers; avoid IEEE-754 for accounting math. */

export const MAX_SAFE_PAise = BigInt(Number.MAX_SAFE_INTEGER);

export function paiseToBigInt(value: number | string | bigint | null | undefined): bigint {
  if (value === null || value === undefined) {
    return BigInt(0);
  }
  if (typeof value === "bigint") {
    return value;
  }
  const text = String(value).trim();
  if (!/^-?\d+$/.test(text)) {
    throw new Error("Invalid paise value");
  }
  return BigInt(text);
}

export function paiseToJsonString(value: number | string | bigint): string {
  if (typeof value === "number") {
    if (!Number.isFinite(value) || !Number.isSafeInteger(value)) {
      throw new Error("Paise JSON integer is outside JavaScript safe-integer range");
    }
  }
  return paiseToBigInt(value).toString();
}

/** Symbol used by {@link formatInrFromPaise}. The app records amounts in INR paise. */
export const CURRENCY_MARK = "₹";

export function formatInrFromPaise(value: number | string | bigint): string {
  const paise = paiseToBigInt(value);
  const zero = BigInt(0);
  const hundred = BigInt(100);
  const negative = paise < zero;
  const abs = negative ? -paise : paise;
  const rupees = abs / hundred;
  const fractional = abs % hundred;
  const rupeesFormatted = rupees.toString().replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  const frac = fractional.toString().padStart(2, "0");
  return `${negative ? "−" : ""}${CURRENCY_MARK}${rupeesFormatted}.${frac}`;
}

export function sumPaise(values: Array<number | string | bigint>): string {
  let total = BigInt(0);
  for (const value of values) {
    total += paiseToBigInt(value);
  }
  return total.toString();
}