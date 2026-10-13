import type { ConfirmRowRequest, PreviewRowResponse } from '../api/types';

/** Rows are pre-selected only when they are new and carry no injection flags; everything else is opt-in. */
export function selectedByDefault(row: PreviewRowResponse): boolean {
  return row.duplicate === 'NONE' && row.flags.length === 0;
}

export function isSkippedDuplicate(row: PreviewRowResponse): boolean {
  return row.duplicate === 'DUPLICATE' || row.duplicate === 'DUPLICATE_IN_BATCH';
}

/** The confirm row is the preview row unchanged, except for the category the user chose (or the suggestion). */
export function toConfirmRow(row: PreviewRowResponse, category: string | undefined): ConfirmRowRequest {
  const chosen = (category ?? row.suggestedCategory ?? '').trim();
  return {
    date: row.date,
    amount: row.amount,
    direction: row.direction,
    description: row.description,
    reference: row.reference,
    category: chosen === '' ? null : chosen,
  };
}

/** Confirm rows for the selected indices, in preview order. */
export function confirmRows(
  rows: PreviewRowResponse[],
  selected: ReadonlySet<number>,
  categories: Readonly<Record<number, string>>,
): ConfirmRowRequest[] {
  return rows.flatMap((row, i) => (selected.has(i) ? [toConfirmRow(row, categories[i])] : []));
}
