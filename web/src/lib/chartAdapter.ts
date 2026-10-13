/**
 * The ONLY place in the app where amounts become numbers, and only so Recharts can position points. Every
 * label, tooltip and table still shows the API's decimal string through formatMoney. Do not import these
 * numbers anywhere else or do arithmetic with them.
 */
import type { DailyClosingResponse } from '../api/types';
import { formatLocalDate } from './dates';
import { formatMoney } from './money';

const DECIMAL = /^-?\d+(\.\d+)?$/;

/** Plot position for a decimal string, or null (a gap in the chart) when it is not a plain decimal. */
export function toPlotValue(amount: string | null | undefined): number | null {
  if (amount == null || !DECIMAL.test(amount.trim())) return null;
  // eslint-disable-next-line no-restricted-syntax -- chart plotting only; see the file comment.
  const value = Number(amount.trim());
  return Number.isFinite(value) ? value : null;
}

export interface MabChartPoint {
  date: string;
  /** "13 Oct 2026" */
  dateLabel: string;
  /** Plot position only. */
  plot: number | null;
  /** What tooltips show: the API string, formatted. */
  balanceText: string;
  isFinal: boolean;
}

export interface MabChartData {
  points: MabChartPoint[];
  /** Plot position of the required MAB reference line, or null when it cannot be plotted. */
  requiredPlot: number | null;
  requiredText: string;
}

export function mabChartData(closings: DailyClosingResponse[], requiredMab: string | null, currency = 'INR'): MabChartData {
  return {
    points: closings.map((c) => ({
      date: c.date,
      dateLabel: formatLocalDate(c.date),
      plot: toPlotValue(c.balance),
      balanceText: formatMoney(c.balance, currency),
      isFinal: c.isFinal,
    })),
    requiredPlot: toPlotValue(requiredMab),
    requiredText: formatMoney(requiredMab, currency),
  };
}

const axisFormatters = new Map<string, Intl.NumberFormat>();

/** Axis tick labels: ticks are chart-generated positions, not API amounts, so a compact format is fine. */
export function formatAxisTick(value: number, currency = 'INR'): string {
  let nf = axisFormatters.get(currency);
  if (!nf) {
    nf = new Intl.NumberFormat('en-IN', { style: 'currency', currency, notation: 'compact', minimumFractionDigits: 0, maximumFractionDigits: 1 });
    axisFormatters.set(currency, nf);
  }
  return nf.format(value);
}
