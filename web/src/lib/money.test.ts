import { describe, expect, it } from 'vitest';
import {
  formatMoney,
  IMPORT_AMOUNT,
  isNegativeAmount,
  LEDGER_AMOUNT,
  normalizeAmountInput,
  SIGNED_LEDGER_AMOUNT,
  validateAmount,
} from './money';

describe('formatMoney', () => {
  it('uses Indian lakh and crore grouping', () => {
    expect(formatMoney('999')).toBe('₹999.00');
    expect(formatMoney('100000')).toBe('₹1,00,000.00');
    expect(formatMoney('12345678.9')).toBe('₹1,23,45,678.90');
    expect(formatMoney('10000000')).toBe('₹1,00,00,000.00');
  });

  it('formats amounts beyond float precision exactly', () => {
    expect(formatMoney('999999999999999.99')).toBe('₹99,99,99,99,99,99,999.99');
    expect(formatMoney('123456789012345678')).toBe('₹1,23,45,67,89,01,23,45,678.00');
  });

  it('keeps paise', () => {
    expect(formatMoney('0.05')).toBe('₹0.05');
    expect(formatMoney('0.5')).toBe('₹0.50');
    expect(formatMoney('1250.50')).toBe('₹1,250.50');
    expect(formatMoney('0')).toBe('₹0.00');
  });

  it('rounds 4-decimal API values for display, half away from zero', () => {
    expect(formatMoney('1250.5000')).toBe('₹1,250.50');
    expect(formatMoney('1250.5049')).toBe('₹1,250.50');
    expect(formatMoney('1250.5050')).toBe('₹1,250.51');
    expect(formatMoney('99999.9950')).toBe('₹1,00,000.00');
    expect(formatMoney('0.0049')).toBe('₹0.00');
  });

  it('formats negatives with the locale sign', () => {
    expect(formatMoney('-1500')).toBe('-₹1,500.00');
    expect(formatMoney('-1234567.8912')).toBe('-₹12,34,567.89');
    expect(formatMoney('-0.50')).toBe('-₹0.50');
    expect(formatMoney('-0.005')).toBe('-₹0.01');
  });

  it('never shows a negative zero', () => {
    expect(formatMoney('-0.0040')).toBe('₹0.00');
    expect(formatMoney('-0')).toBe('₹0.00');
  });

  it('uses each currency’s own fraction digits', () => {
    expect(formatMoney('1234.5', 'USD')).toBe('$1,234.50');
    expect(formatMoney('1234.5', 'JPY')).toBe('JP¥1,235');
  });

  it('returns non-decimal input unchanged and a dash for missing values', () => {
    expect(formatMoney('abc')).toBe('abc');
    expect(formatMoney('1e5')).toBe('1e5');
    expect(formatMoney(null)).toBe('—');
    expect(formatMoney(undefined)).toBe('—');
  });
});

describe('isNegativeAmount', () => {
  it('inspects the string only', () => {
    expect(isNegativeAmount('-1.00')).toBe(true);
    expect(isNegativeAmount('-0.0000')).toBe(false);
    expect(isNegativeAmount('5')).toBe(false);
    expect(isNegativeAmount(null)).toBe(false);
  });
});

describe('amount validation', () => {
  it('normalizes typed separators', () => {
    expect(normalizeAmountInput(' ₹1,25,000.50 ')).toBe('125000.50');
  });

  it('accepts ledger amounts with up to 4 decimals', () => {
    expect(validateAmount('1250.1234', LEDGER_AMOUNT, { required: true })).toBeNull();
    expect(validateAmount('1250.12345', LEDGER_AMOUNT)).not.toBeNull();
    expect(validateAmount('-5', LEDGER_AMOUNT)).not.toBeNull();
    expect(validateAmount('-5', SIGNED_LEDGER_AMOUNT)).toBeNull();
  });

  it('limits import amounts to paise', () => {
    expect(validateAmount('60', IMPORT_AMOUNT, { required: true, positive: true })).toBeNull();
    expect(validateAmount('60.125', IMPORT_AMOUNT)).not.toBeNull();
    expect(validateAmount('0.00', IMPORT_AMOUNT, { positive: true })).toBe('The amount must be greater than zero.');
  });

  it('enforces the 12 integer digit cap and required', () => {
    expect(validateAmount('999999999999', LEDGER_AMOUNT)).toBeNull();
    expect(validateAmount('1000000000000', LEDGER_AMOUNT)).not.toBeNull();
    expect(validateAmount('', LEDGER_AMOUNT, { required: true })).toBe('Enter an amount.');
    expect(validateAmount('', LEDGER_AMOUNT)).toBeNull();
    expect(validateAmount('1e3', LEDGER_AMOUNT)).not.toBeNull();
  });
});
