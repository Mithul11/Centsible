import { describe, expect, it } from 'vitest';
import { formatAxisTick, mabChartData, toPlotValue } from './chartAdapter';

describe('toPlotValue', () => {
  it('converts plain decimal strings for plotting', () => {
    expect(toPlotValue('1250.5000')).toBe(1250.5);
    expect(toPlotValue('-300')).toBe(-300);
    expect(toPlotValue(' 0.00 ')).toBe(0);
  });
  it('returns null for anything else so the chart shows a gap', () => {
    expect(toPlotValue(null)).toBeNull();
    expect(toPlotValue('')).toBeNull();
    expect(toPlotValue('1e5')).toBeNull();
    expect(toPlotValue('₹100')).toBeNull();
    expect(toPlotValue('Infinity')).toBeNull();
  });
});

describe('mabChartData', () => {
  it('keeps the formatted API string for tooltips next to the plot value', () => {
    const data = mabChartData(
      [
        { date: '2026-10-01', balance: '1234567.8900', isFinal: true },
        { date: '2026-10-02', balance: '-50.5', isFinal: false },
      ],
      '10000.0000',
    );
    expect(data.points).toEqual([
      { date: '2026-10-01', dateLabel: '1 Oct 2026', plot: 1234567.89, balanceText: '₹12,34,567.89', isFinal: true },
      { date: '2026-10-02', dateLabel: '2 Oct 2026', plot: -50.5, balanceText: '-₹50.50', isFinal: false },
    ]);
    expect(data.requiredPlot).toBe(10000);
    expect(data.requiredText).toBe('₹10,000.00');
  });
  it('handles a missing requirement', () => {
    const data = mabChartData([], null);
    expect(data.points).toEqual([]);
    expect(data.requiredPlot).toBeNull();
    expect(data.requiredText).toBe('—');
  });
});

describe('formatAxisTick', () => {
  it('uses compact Indian notation', () => {
    expect(formatAxisTick(0)).toBe('₹0');
    expect(formatAxisTick(150000)).toMatch(/1\.5L/);
  });
});
