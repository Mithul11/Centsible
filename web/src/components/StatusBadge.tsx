import type { StatusInfo } from '../lib/planning';

/** A coloured status pill. The text always states the status, so colour is never the only signal. */
export function StatusBadge({ info, className }: { info: StatusInfo; className?: string }) {
  return (
    <span className={`badge badge-tone-${info.tone} ${className ?? ''}`} title={info.description}>
      {info.label}
    </span>
  );
}
