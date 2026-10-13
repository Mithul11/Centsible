/**
 * Pure helpers for the planning screens: status labels and tones, month strings and progress-bar widths.
 * Percentages and amounts come from the API as decimal strings and are only inspected as text here.
 */
import { todayInIndia } from './dates';

export type Tone = 'ok' | 'warn' | 'danger' | 'neutral';

export interface StatusInfo {
  label: string;
  tone: Tone;
  /** Longer explanation for screen readers and help text. */
  description?: string;
}

function lookup(map: Record<string, StatusInfo>, value: string | null | undefined): StatusInfo {
  if (!value) return { label: 'Unknown', tone: 'neutral' };
  return map[value] ?? { label: value, tone: 'neutral' };
}

const BUDGET_ALERTS: Record<string, StatusInfo> = {
  NONE: { label: 'Within budget', tone: 'ok' },
  NEAR_LIMIT: { label: '80% or more used', tone: 'warn', description: 'This budget has reached 80% of its limit.' },
  LIMIT_REACHED: { label: 'Limit reached', tone: 'danger', description: 'This budget has reached 100% or more of its limit.' },
};
export const budgetAlertInfo = (alert: string | null | undefined) => lookup(BUDGET_ALERTS, alert);

const GOAL_STATUSES: Record<string, StatusInfo> = {
  IN_PROGRESS: { label: 'In progress', tone: 'neutral' },
  ACHIEVED: { label: 'Achieved', tone: 'ok' },
  OVERDUE: { label: 'Overdue', tone: 'danger', description: 'The target date has passed before the target was reached.' },
};
export const goalStatusInfo = (status: string | null | undefined) => lookup(GOAL_STATUSES, status);

const INSTALMENT_STATUSES: Record<string, StatusInfo> = {
  PAID: { label: 'Paid', tone: 'ok', description: 'A matching debit was found.' },
  UPCOMING: { label: 'Upcoming', tone: 'neutral', description: 'The due date has not arrived yet.' },
  DUE: { label: 'Due', tone: 'warn', description: 'Due now; no matching debit yet, still within the grace period.' },
  MISSED: { label: 'Missed', tone: 'danger', description: 'No matching debit after the due date and grace period.' },
};
export const instalmentStatusInfo = (status: string | null | undefined) => lookup(INSTALMENT_STATUSES, status);

const MAB_STATUSES: Record<string, StatusInfo> = {
  ALREADY_SECURED: {
    label: 'Already secured',
    tone: 'ok',
    description: 'The average is met for this month whatever the balance on the remaining days.',
  },
  ON_TRACK: {
    label: 'On track',
    tone: 'ok',
    description: 'Keeping the current balance for the rest of the month meets the requirement.',
  },
  AT_RISK: {
    label: 'At risk',
    tone: 'warn',
    description: 'The current balance is below the balance needed on each remaining day.',
  },
  MET: { label: 'Met', tone: 'ok', description: 'The month is over and the average met the requirement.' },
  MISSED: { label: 'Missed', tone: 'danger', description: 'The month is over and the average fell short.' },
};
export const mabStatusInfo = (status: string | null | undefined) => lookup(MAB_STATUSES, status);

const SAFE_TO_SPEND: Record<string, StatusInfo> = {
  OK: { label: 'Available to spend', tone: 'ok' },
  ZERO: { label: 'Nothing left to spend', tone: 'warn', description: 'Your commitments use up the whole available balance.' },
  SHORTFALL: {
    label: 'Shortfall',
    tone: 'danger',
    description: "This month's commitments are more than your available balance.",
  },
};
export const safeToSpendInfo = (status: string | null | undefined) => lookup(SAFE_TO_SPEND, status);

const PLAN_LINE_KINDS: Record<string, string> = { INCOME: 'Income', EXPENSE: 'Expense', SAVING: 'Saving' };
export const planLineKindLabel = (kind: string) => PLAN_LINE_KINDS[kind] ?? kind;

// ---------------------------------------------------------------- months

const MONTH = /^(\d{4})-(0[1-9]|1[0-2])$/;

export function isValidMonth(value: string): boolean {
  return MONTH.test(value);
}

/** The current month in India, "2026-10". */
export function currentMonthInIndia(now: Date = new Date()): string {
  return todayInIndia(now).slice(0, 7);
}

function split(month: string): [number, number] {
  const m = MONTH.exec(month);
  if (!m) throw new RangeError(`Not a month: ${month}`);
  return [Number.parseInt(m[1] ?? '', 10), Number.parseInt(m[2] ?? '', 10)];
}

function join(year: number, month: number): string {
  return `${String(year).padStart(4, '0')}-${String(month).padStart(2, '0')}`;
}

/** "2026-10" shifted by -1 is "2026-09"; by 3 is "2027-01". */
export function shiftMonth(month: string, delta: number): string {
  const [year, mon] = split(month);
  const index = year * 12 + (mon - 1) + delta;
  return join(Math.floor(index / 12), (index % 12) + 1);
}

/** First and last calendar day of a month, e.g. 2024-02 gives 2024-02-01 and 2024-02-29. */
export function monthBounds(month: string): { from: string; to: string } {
  const [year, mon] = split(month);
  const lastDay = new Date(Date.UTC(year, mon, 0)).getUTCDate();
  return { from: `${month}-01`, to: `${month}-${String(lastDay).padStart(2, '0')}` };
}

const monthFormat = new Intl.DateTimeFormat('en-IN', { month: 'long', year: 'numeric', timeZone: 'UTC' });

/** "2026-10" becomes "October 2026". */
export function formatMonth(month: string | null | undefined): string {
  if (!month) return '—';
  const m = MONTH.exec(month);
  if (!m) return month;
  const [year, mon] = split(month);
  return monthFormat.format(new Date(Date.UTC(year, mon - 1, 1)));
}

// ---------------------------------------------------------------- progress bars

const PERCENT = /^(-)?(\d+)(?:\.(\d+))?$/;

/**
 * CSS width for a progress bar from an API percentage string, clamped to 0–100 by inspecting the text only.
 * "62.50" stays "62.50", "134.00" becomes "100", "-3" or junk becomes "0". The displayed figure is always
 * the API's own string; this only sizes the bar.
 */
export function barWidth(percent: string | null | undefined): string {
  const m = PERCENT.exec((percent ?? '').trim());
  if (!m || m[1] === '-') return '0';
  const intPart = (m[2] ?? '0').replace(/^0+(?=\d)/, '');
  if (intPart.length >= 3) return '100';
  return m[3] ? `${intPart}.${m[3]}` : intPart;
}
