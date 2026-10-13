/**
 * Display formatting and input validation for money. Amounts arrive from the API as decimal strings
 * ("1250.5000") and are never converted to floating point. The integer part is formatted as a BigInt so
 * lakh/crore grouping is exact for any size; the fraction is rounded on the digit string (half away from
 * zero, as Intl does) for display only.
 */

const DECIMAL = /^(-)?(\d+)(?:\.(\d+))?$/;

const formatters = new Map<string, Intl.NumberFormat>();

function formatterFor(currency: string): Intl.NumberFormat {
  let nf = formatters.get(currency);
  if (!nf) {
    nf = new Intl.NumberFormat('en-IN', { style: 'currency', currency });
    formatters.set(currency, nf);
  }
  return nf;
}

/**
 * Rounds a non-negative decimal (given as digit strings) to `digits` fraction digits, half away from zero.
 * Returns the integer part as a BigInt and the fraction as a zero-padded digit string.
 */
export function roundDecimalString(intPart: string, fracPart: string, digits: number): [bigint, string] {
  const kept = fracPart.slice(0, digits).padEnd(digits, '0');
  const firstDropped = fracPart.charAt(digits);
  let units = BigInt(intPart + kept);
  if (firstDropped !== '' && firstDropped >= '5') {
    units += 1n;
  }
  const scale = 10n ** BigInt(digits);
  const integer = units / scale;
  const fraction = digits === 0 ? '' : (units % scale).toString().padStart(digits, '0');
  return [integer, fraction];
}

/**
 * Formats a decimal string as currency, e.g. "12345678.9" becomes "₹1,23,45,678.90".
 * Anything that is not a plain decimal string is returned unchanged so data is never silently hidden.
 */
export function formatMoney(amount: string | null | undefined, currency = 'INR'): string {
  if (amount == null) {
    return '—';
  }
  const match = DECIMAL.exec(amount.trim());
  if (!match) {
    return amount;
  }
  const minus = match[1];
  const intPart = match[2] ?? '0';
  const fracPart = match[3] ?? '';
  const nf = formatterFor(currency);
  const digits = nf.resolvedOptions().maximumFractionDigits ?? 2;
  const [integer, fraction] = roundDecimalString(intPart, fracPart, digits);
  const isZero = integer === 0n && !/[1-9]/.test(fraction);
  const negative = minus === '-' && !isZero;

  // Intl supplies the locale's grouping, symbol and sign placement; only the fraction digits are substituted.
  let parts: Intl.NumberFormatPart[];
  if (!negative) {
    parts = nf.formatToParts(integer);
  } else if (integer === 0n) {
    parts = nf.formatToParts(-1n).map((p) => (p.type === 'integer' ? { ...p, value: '0' } : p));
  } else {
    parts = nf.formatToParts(-integer);
  }
  return parts.map((p) => (p.type === 'fraction' ? fraction : p.value)).join('');
}

/** True when the decimal string is negative and not zero. String inspection only. */
export function isNegativeAmount(amount: string | null | undefined): boolean {
  if (amount == null) return false;
  const trimmed = amount.trim();
  return trimmed.startsWith('-') && /[1-9]/.test(trimmed);
}

export interface AmountRules {
  /** Maximum digits after the decimal point. */
  maxDecimals: number;
  /** Whether a leading minus sign is allowed (e.g. a card's opening dues). */
  allowNegative?: boolean;
  /** Maximum integer digits; the API accepts amounts below 10^12. */
  maxIntegerDigits?: number;
}

/** Ledger amounts: up to 12 integer digits and 4 decimals (LedgerDtos.AMOUNT_PATTERN). */
export const LEDGER_AMOUNT: AmountRules = { maxDecimals: 4 };
/** Signed ledger amount (opening balance, LedgerDtos.SIGNED_AMOUNT_PATTERN). */
export const SIGNED_LEDGER_AMOUNT: AmountRules = { maxDecimals: 4, allowNegative: true };
/** Import rows: rupees and paise only (ImportDtos.ROW_AMOUNT_PATTERN). */
export const IMPORT_AMOUNT: AmountRules = { maxDecimals: 2 };

/** Removes thousands separators, spaces and a leading rupee sign the user may type. Pure string edits. */
export function normalizeAmountInput(raw: string): string {
  return raw.trim().replace(/^₹/, '').replace(/[,\s]/g, '');
}

export function amountPattern(rules: AmountRules): RegExp {
  const intDigits = rules.maxIntegerDigits ?? 12;
  const sign = rules.allowNegative ? '-?' : '';
  return new RegExp(`^${sign}\\d{1,${intDigits}}(\\.\\d{1,${rules.maxDecimals}})?$`);
}

/** Returns an error message, or null when the (normalized) input is a valid amount string. */
export function validateAmount(
  raw: string,
  rules: AmountRules,
  opts: { required?: boolean; positive?: boolean } = {},
): string | null {
  const value = normalizeAmountInput(raw);
  if (value === '') {
    return opts.required ? 'Enter an amount.' : null;
  }
  if (!amountPattern(rules).test(value)) {
    const sign = rules.allowNegative ? ', optionally negative,' : '';
    return `Enter a number${sign} with at most ${rules.maxIntegerDigits ?? 12} digits before and ${rules.maxDecimals} after the decimal point.`;
  }
  if (opts.positive && !/[1-9]/.test(value)) {
    return 'The amount must be greater than zero.';
  }
  return null;
}
