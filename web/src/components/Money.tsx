import { formatMoney, isNegativeAmount } from '../lib/money';

/** Displays a decimal-string amount. The string is never converted to a number. */
export function Money({ amount, currency = 'INR', className }: { amount: string | null | undefined; currency?: string; className?: string }) {
  const negative = isNegativeAmount(amount);
  return <span className={`money ${negative ? 'money-negative' : ''} ${className ?? ''}`}>{formatMoney(amount, currency)}</span>;
}
