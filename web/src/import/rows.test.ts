import { describe, expect, it } from 'vitest';
import type { PreviewRowResponse } from '../api/types';
import { confirmRows, selectedByDefault, toConfirmRow } from './rows';

function row(overrides: Partial<PreviewRowResponse> = {}): PreviewRowResponse {
  return {
    lineNumber: 2,
    date: '2026-10-01',
    amount: '60.00',
    currency: 'INR',
    direction: 'DEBIT',
    description: 'UPI AUTO RICKSHAW',
    reference: 'R1',
    duplicate: 'NONE',
    suggestedCategory: 'Transport',
    categorySource: 'RULE',
    flags: [],
    ...overrides,
  };
}

describe('import rows', () => {
  it('pre-selects only new, unflagged rows', () => {
    expect(selectedByDefault(row())).toBe(true);
    expect(selectedByDefault(row({ duplicate: 'DUPLICATE' }))).toBe(false);
    expect(selectedByDefault(row({ duplicate: 'POSSIBLE_DUPLICATE' }))).toBe(false);
    expect(selectedByDefault(row({ flags: ['EMBEDDED_URL'] }))).toBe(false);
  });

  it('keeps the amount string untouched and applies the chosen category', () => {
    const r = row({ amount: '1250.50' });
    expect(toConfirmRow(r, undefined)).toEqual({
      date: '2026-10-01',
      amount: '1250.50',
      direction: 'DEBIT',
      description: 'UPI AUTO RICKSHAW',
      reference: 'R1',
      category: 'Transport',
    });
    expect(toConfirmRow(r, ' Travel ').category).toBe('Travel');
    expect(toConfirmRow(r, '').category).toBeNull();
    expect(toConfirmRow(row({ suggestedCategory: null }), undefined).category).toBeNull();
  });

  it('builds confirm rows in preview order for the selection', () => {
    const rows = [row({ lineNumber: 2 }), row({ lineNumber: 3, amount: '5.00' }), row({ lineNumber: 4, amount: '7.00' })];
    const out = confirmRows(rows, new Set([2, 0]), { 2: 'Food' });
    expect(out.map((r) => r.amount)).toEqual(['60.00', '7.00']);
    expect(out[1]?.category).toBe('Food');
  });
});
