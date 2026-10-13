import { barWidth, type Tone } from '../lib/planning';

/**
 * A progress bar sized from the API's percentage string. The bar is decorative; the percentage text (exactly as
 * returned by the API) is what is read out.
 */
export function ProgressBar({ percent, tone, label }: { percent: string; tone: Tone; label: string }) {
  return (
    <div className="progress">
      <div className="progress-track" aria-hidden="true">
        <div className={`progress-fill progress-${tone}`} style={{ width: `${barWidth(percent)}%` }} />
      </div>
      <span className="small">
        {percent}% {label}
      </span>
    </div>
  );
}
