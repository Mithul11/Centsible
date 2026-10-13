/** All dates are shown in India time. API LocalDates ("2026-10-13") are calendar dates and never shifted. */
export const INDIA_TZ = 'Asia/Kolkata';

const LOCAL_DATE = /^(\d{4})-(\d{2})-(\d{2})$/;

const dateFormat = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  timeZone: 'UTC',
});
const instantFormat = new Intl.DateTimeFormat('en-IN', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  hour: 'numeric',
  minute: '2-digit',
  timeZone: INDIA_TZ,
  timeZoneName: 'short',
});
const isoDayInIndia = new Intl.DateTimeFormat('en-CA', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  timeZone: INDIA_TZ,
});

/** "2026-10-13" becomes "13 Oct 2026". */
export function formatLocalDate(value: string | null | undefined): string {
  if (!value) return '—';
  const m = LOCAL_DATE.exec(value);
  if (!m) return value;
  const year = Number.parseInt(m[1] ?? '', 10);
  const month = Number.parseInt(m[2] ?? '', 10);
  const day = Number.parseInt(m[3] ?? '', 10);
  return dateFormat.format(new Date(Date.UTC(year, month - 1, day)));
}

/** An ISO instant from the API, shown in Asia/Kolkata. */
export function formatInstant(value: string | null | undefined): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return instantFormat.format(date);
}

/** Today's date in India as YYYY-MM-DD (for date inputs and defaults). */
export function todayInIndia(now: Date = new Date()): string {
  return isoDayInIndia.format(now);
}

/** True when an instant is in the past. */
export function isPast(value: string | null | undefined, now: Date = new Date()): boolean {
  if (!value) return false;
  const t = new Date(value).getTime();
  return !Number.isNaN(t) && t < now.getTime();
}
