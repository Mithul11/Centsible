import { useId, useState } from 'react';
import { formatMonth, isValidMonth, shiftMonth } from '../lib/planning';

/** Previous / month input / next. Uses a native month input (falls back to text "yyyy-MM" where unsupported). */
export function MonthPicker({ month, onChange, label = 'Month' }: { month: string; onChange: (month: string) => void; label?: string }) {
  const id = useId();
  const [draft, setDraft] = useState(month);
  const [shown, setShown] = useState(month);
  if (shown !== month) {
    setShown(month);
    setDraft(month);
  }
  const invalid = draft !== '' && !isValidMonth(draft);

  return (
    <div className="month-picker" role="group" aria-label={label}>
      <button type="button" className="btn" onClick={() => onChange(shiftMonth(month, -1))}>
        <span aria-hidden="true">‹</span> <span className="visually-hidden">Previous month,</span> {formatMonth(shiftMonth(month, -1))}
      </button>
      <div className="field field-inline">
        <label htmlFor={id}>{label}</label>
        <input
          id={id}
          type="month"
          value={draft}
          pattern="\d{4}-\d{2}"
          placeholder="yyyy-mm"
          aria-invalid={invalid || undefined}
          onChange={(e) => {
            setDraft(e.target.value);
            if (isValidMonth(e.target.value)) onChange(e.target.value);
          }}
        />
      </div>
      <button type="button" className="btn" onClick={() => onChange(shiftMonth(month, 1))}>
        <span className="visually-hidden">Next month,</span> {formatMonth(shiftMonth(month, 1))} <span aria-hidden="true">›</span>
      </button>
    </div>
  );
}
