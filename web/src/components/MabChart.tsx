import { CartesianGrid, Line, LineChart, ReferenceLine, ResponsiveContainer, Tooltip, XAxis, YAxis, type TooltipContentProps } from 'recharts';
import type { DailyClosingResponse } from '../api/types';
import { formatAxisTick, mabChartData, type MabChartPoint } from '../lib/chartAdapter';

function ChartTooltip({ active, payload }: TooltipContentProps) {
  const point = payload?.[0]?.payload as MabChartPoint | undefined;
  if (!active || !point) return null;
  return (
    <div className="chart-tooltip">
      <strong>{point.dateLabel}</strong>
      <div>
        Closing balance: {point.balanceText}
        {!point.isFinal && ' (today, so far)'}
      </div>
    </div>
  );
}

/**
 * Daily closing balances with the required MAB as a reference line. Amounts are converted to numbers only in the
 * chart adapter, for plotting; the tooltip shows the formatted API strings. The table beside it is the
 * accessible equivalent.
 */
export function MabChart({ closings, requiredMab, currency }: { closings: DailyClosingResponse[]; requiredMab: string; currency: string }) {
  const data = mabChartData(closings, requiredMab, currency);
  return (
    <figure className="chart" aria-label={`Daily closing balances. Required average ${data.requiredText}. Details in the table below.`}>
      <ResponsiveContainer width="100%" height={280}>
        <LineChart data={data.points} margin={{ top: 12, right: 16, bottom: 4, left: 8 }}>
          <CartesianGrid stroke="#d5dae1" strokeDasharray="3 3" />
          <XAxis dataKey="dateLabel" tick={{ fill: '#4a5568', fontSize: 12 }} minTickGap={24} />
          <YAxis tick={{ fill: '#4a5568', fontSize: 12 }} tickFormatter={(v: number) => formatAxisTick(v, currency)} width={72} />
          <Tooltip content={ChartTooltip} />
          {data.requiredPlot !== null && (
            <ReferenceLine
              y={data.requiredPlot}
              stroke="#b42318"
              strokeDasharray="6 4"
              label={{ value: `Required ${data.requiredText}`, fill: '#912018', fontSize: 12, position: 'insideTopRight' }}
            />
          )}
          <Line type="monotone" dataKey="plot" name="Closing balance" stroke="#0b5cad" strokeWidth={2} dot={false} connectNulls={false} />
        </LineChart>
      </ResponsiveContainer>
      <figcaption className="muted small">Blue line: closing balance each day. Dashed red line: required monthly average.</figcaption>
    </figure>
  );
}
