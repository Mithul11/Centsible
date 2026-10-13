import { describe, expect, it } from 'vitest';
import {
  barWidth,
  budgetAlertInfo,
  currentMonthInIndia,
  formatMonth,
  instalmentStatusInfo,
  isValidMonth,
  mabStatusInfo,
  monthBounds,
  safeToSpendInfo,
  shiftMonth,
} from './planning';

describe('barWidth', () => {
  it('keeps percentages between 0 and 100 as given', () => {
    expect(barWidth('62.50')).toBe('62.50');
    expect(barWidth('0.00')).toBe('0.00');
    expect(barWidth('7')).toBe('7');
    expect(barWidth('080.5')).toBe('80.5');
  });
  it('caps at 100 and floors at 0', () => {
    expect(barWidth('100.00')).toBe('100');
    expect(barWidth('134.25')).toBe('100');
    expect(barWidth('12000')).toBe('100');
    expect(barWidth('-3.5')).toBe('0');
  });
  it('treats junk and null as 0', () => {
    expect(barWidth(null)).toBe('0');
    expect(barWidth('abc')).toBe('0');
    expect(barWidth('1e3')).toBe('0');
  });
});

describe('months', () => {
  it('validates yyyy-MM', () => {
    expect(isValidMonth('2026-10')).toBe(true);
    expect(isValidMonth('2026-13')).toBe(false);
    expect(isValidMonth('2026-1')).toBe(false);
  });
  it('shifts across year boundaries', () => {
    expect(shiftMonth('2026-10', -1)).toBe('2026-09');
    expect(shiftMonth('2026-12', 1)).toBe('2027-01');
    expect(shiftMonth('2026-01', -1)).toBe('2025-12');
    expect(shiftMonth('2026-10', 15)).toBe('2028-01');
  });
  it('gives month bounds including leap years', () => {
    expect(monthBounds('2024-02')).toEqual({ from: '2024-02-01', to: '2024-02-29' });
    expect(monthBounds('2026-02')).toEqual({ from: '2026-02-01', to: '2026-02-28' });
    expect(monthBounds('2026-10')).toEqual({ from: '2026-10-01', to: '2026-10-31' });
  });
  it('uses India time for the current month', () => {
    // 31 Oct 2026 19:00 UTC is already 1 Nov 2026 in India.
    expect(currentMonthInIndia(new Date('2026-10-31T19:00:00Z'))).toBe('2026-11');
    expect(currentMonthInIndia(new Date('2026-10-31T18:00:00Z'))).toBe('2026-10');
  });
  it('formats months for display', () => {
    expect(formatMonth('2026-10')).toBe('October 2026');
    expect(formatMonth('oops')).toBe('oops');
  });
});

describe('status labels', () => {
  it('maps known statuses to labels and tones', () => {
    expect(budgetAlertInfo('NEAR_LIMIT')).toMatchObject({ label: '80% or more used', tone: 'warn' });
    expect(budgetAlertInfo('LIMIT_REACHED').tone).toBe('danger');
    expect(instalmentStatusInfo('MISSED')).toMatchObject({ label: 'Missed', tone: 'danger' });
    expect(instalmentStatusInfo('PAID').tone).toBe('ok');
    expect(mabStatusInfo('ALREADY_SECURED').label).toBe('Already secured');
    expect(mabStatusInfo('AT_RISK').tone).toBe('warn');
    expect(safeToSpendInfo('SHORTFALL')).toMatchObject({ label: 'Shortfall', tone: 'danger' });
  });
  it('shows unknown statuses as they are instead of hiding them', () => {
    expect(mabStatusInfo('NEW_STATUS')).toEqual({ label: 'NEW_STATUS', tone: 'neutral' });
    expect(instalmentStatusInfo(null)).toEqual({ label: 'Unknown', tone: 'neutral' });
  });
});
