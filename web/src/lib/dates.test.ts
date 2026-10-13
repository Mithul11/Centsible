import { describe, expect, it } from 'vitest';
import { formatInstant, formatLocalDate, isPast, todayInIndia } from './dates';

describe('dates', () => {
  it('formats calendar dates without a timezone shift', () => {
    expect(formatLocalDate('2026-01-01')).toBe('1 Jan 2026');
    expect(formatLocalDate('2026-12-31')).toBe('31 Dec 2026');
    expect(formatLocalDate(null)).toBe('—');
    expect(formatLocalDate('garbage')).toBe('garbage');
  });

  it('shows instants in India time', () => {
    // 20:00 UTC is 01:30 the next day in Asia/Kolkata.
    const shown = formatInstant('2026-03-31T20:00:00Z');
    expect(shown).toContain('1 Apr 2026');
    expect(shown).toMatch(/1:30/);
    expect(shown).toMatch(/IST/);
  });

  it('computes today in India', () => {
    expect(todayInIndia(new Date('2026-03-31T19:00:00Z'))).toBe('2026-04-01');
    expect(todayInIndia(new Date('2026-03-31T18:00:00Z'))).toBe('2026-03-31');
  });

  it('detects past instants', () => {
    const now = new Date('2026-05-01T00:00:00Z');
    expect(isPast('2026-04-30T23:59:59Z', now)).toBe(true);
    expect(isPast('2026-05-01T00:00:01Z', now)).toBe(false);
    expect(isPast(null, now)).toBe(false);
  });
});
