import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import type { ApiResponse } from '../api/client';
import { queryKeys } from '../api/endpoints';
import type { ConfirmResponse, ConfirmRowRequest, PreviewResponse } from '../api/types';
import { CATEGORY_LIST_ID } from '../components/CategoryOptions';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { formatLocalDate } from '../lib/dates';
import { DUPLICATE_LABELS, DUPLICATE_SHORT, FLAG_LABELS } from '../lib/labels';
import { confirmRows, isSkippedDuplicate, selectedByDefault } from './rows';

export interface PreviewReviewProps {
  preview: PreviewResponse;
  /** Sends the confirm request; the caller derives the Idempotency-Key from the rows. */
  confirm: (rows: ConfirmRowRequest[]) => Promise<ApiResponse<ConfirmResponse>>;
  onStartOver: () => void;
  /** After a successful confirm, with the preview indices that were sent (e.g. to clear pending email alerts). */
  onConfirmed?: (indices: number[]) => void;
}

/** Preview table with duplicate and injection flags, row selection and category edits, then confirm. */
export function PreviewReview({ preview, confirm, onStartOver, onConfirmed }: PreviewReviewProps) {
  const queryClient = useQueryClient();
  const [selected, setSelected] = useState<Set<number>>(
    () => new Set(preview.rows.flatMap((row, i) => (selectedByDefault(row) ? [i] : []))),
  );
  const [categories, setCategories] = useState<Record<number, string>>({});

  const submit = useMutation({
    mutationFn: () => confirm(confirmRows(preview.rows, selected, categories)),
    onSuccess: () => {
      onConfirmed?.(preview.rows.flatMap((_, i) => (selected.has(i) ? [i] : [])));
      void queryClient.invalidateQueries({ queryKey: queryKeys.categories });
      void queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      void queryClient.invalidateQueries({ queryKey: queryKeys.accounts });
    },
  });

  const done = submit.isSuccess;
  const result = submit.data?.data;

  function toggle(index: number) {
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(index)) next.delete(index);
      else next.add(index);
      return next;
    });
  }

  const { summary } = preview;
  return (
    <div className="stack">
      <div className="card">
        <h2>Preview</h2>
        <p className="muted">Nothing has been saved yet. Review the rows, choose which to keep, then confirm.</p>
        <ul className="summary-list">
          <li>
            <strong>{summary.rows}</strong> rows read
          </li>
          <li className={summary.errors > 0 ? 'text-error' : undefined}>
            <strong>{summary.errors}</strong> rows could not be read
          </li>
          <li>
            <strong>{summary.duplicates}</strong> duplicates (skipped)
          </li>
          <li>
            <strong>{summary.possibleDuplicates}</strong> possible duplicates
          </li>
          <li className={summary.flagged > 0 ? 'text-warn' : undefined}>
            <strong>{summary.flagged}</strong> with suspicious text
          </li>
        </ul>
        {summary.flagged > 0 && (
          <p className="alert alert-warn">
            Some descriptions contain instruction-like text or links. They are shown as plain text and never acted on.
            These rows are not selected by default; include them only if they are genuine transactions.
          </p>
        )}
      </div>

      {preview.errors.length > 0 && (
        <div className="card">
          <h3>Rows that could not be read</h3>
          <ul>
            {preview.errors.map((e) => (
              <li key={`${e.lineNumber}-${e.message}`}>
                Line {e.lineNumber}: {e.message}
              </li>
            ))}
          </ul>
        </div>
      )}

      {preview.rows.length > 0 && (
        <>
          <div className="button-row">
            <button type="button" className="btn" disabled={done} onClick={() => setSelected(new Set(preview.rows.map((_, i) => i)))}>
              Select all
            </button>
            <button
              type="button"
              className="btn"
              disabled={done}
              onClick={() => setSelected(new Set(preview.rows.flatMap((row, i) => (selectedByDefault(row) ? [i] : []))))}
            >
              Select new only
            </button>
            <button type="button" className="btn" disabled={done} onClick={() => setSelected(new Set())}>
              Select none
            </button>
            <span className="muted" aria-live="polite">
              {selected.size} of {preview.rows.length} selected
            </span>
          </div>
          <div className="table-wrap" role="region" aria-label="Preview rows" tabIndex={0}>
            <table className="preview-table">
              <caption className="visually-hidden">Rows to import</caption>
              <thead>
                <tr>
                  <th scope="col">Include</th>
                  <th scope="col">Line</th>
                  <th scope="col">Date</th>
                  <th scope="col">Description</th>
                  <th scope="col" className="num">
                    Amount
                  </th>
                  <th scope="col">Status</th>
                  <th scope="col">Category</th>
                </tr>
              </thead>
              <tbody>
                {preview.rows.map((row, i) => {
                  const flagged = row.flags.length > 0;
                  const rowClass = [
                    flagged ? 'row-flagged' : '',
                    isSkippedDuplicate(row) ? 'row-duplicate' : '',
                    row.duplicate === 'POSSIBLE_DUPLICATE' ? 'row-possible' : '',
                  ].join(' ');
                  return (
                    <tr key={`${row.lineNumber}-${i}`} className={rowClass}>
                      <td>
                        <input
                          type="checkbox"
                          checked={selected.has(i)}
                          onChange={() => toggle(i)}
                          disabled={done}
                          aria-label={`Include line ${row.lineNumber}`}
                        />
                      </td>
                      <td>{row.lineNumber}</td>
                      <td className="nowrap">{formatLocalDate(row.date)}</td>
                      <td className="description-cell">
                        <span className="untrusted-text">{row.description || '(no description)'}</span>
                        {row.reference && <span className="muted small block">Ref: {row.reference}</span>}
                        {flagged && (
                          <ul className="flag-list" aria-label="Warnings">
                            {row.flags.map((f) => (
                              <li key={f}>⚠ {FLAG_LABELS[f] ?? f}</li>
                            ))}
                          </ul>
                        )}
                      </td>
                      <td className={`num ${row.direction === 'DEBIT' ? 'amount-out' : 'amount-in'}`}>
                        <span className="visually-hidden">{row.direction === 'DEBIT' ? 'Money out' : 'Money in'} </span>
                        <span aria-hidden="true">{row.direction === 'DEBIT' ? '− ' : '+ '}</span>
                        <Money amount={row.amount} currency={row.currency} />
                      </td>
                      <td>
                        <span className={`badge badge-${row.duplicate.toLowerCase()}`} title={DUPLICATE_LABELS[row.duplicate]}>
                          {DUPLICATE_SHORT[row.duplicate]}
                        </span>
                        {row.duplicate !== 'NONE' && <span className="visually-hidden">: {DUPLICATE_LABELS[row.duplicate]}</span>}
                      </td>
                      <td>
                        <label className="visually-hidden" htmlFor={`cat-${i}`}>
                          Category for line {row.lineNumber}
                        </label>
                        <input
                          id={`cat-${i}`}
                          list={CATEGORY_LIST_ID}
                          className="input-compact"
                          value={categories[i] ?? row.suggestedCategory ?? ''}
                          onChange={(e) => setCategories((c) => ({ ...c, [i]: e.target.value }))}
                          maxLength={64}
                          disabled={done}
                          placeholder="Uncategorized"
                        />
                        {row.categorySource && categories[i] === undefined && (
                          <span className="muted small block">
                            {row.categorySource === 'RULE' ? 'From your rule' : 'Suggested by the categorizer'}
                          </span>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </>
      )}

      <ProblemAlert error={submit.error} />
      {result && (
        <div className="alert alert-success" role="status">
          <p className="alert-title">Import confirmed</p>
          <p>
            {result.created} created, {result.alreadyConfirmed} already confirmed earlier, {result.skippedDuplicates} skipped as duplicates.
          </p>
          <p>
            <Link to={`/transactions?accountId=${encodeURIComponent(result.accountId)}`}>View transactions</Link>
          </p>
        </div>
      )}
      <div className="button-row">
        {!done && (
          <button
            type="button"
            className="btn btn-primary"
            onClick={() => submit.mutate()}
            disabled={submit.isPending || selected.size === 0}
          >
            {submit.isPending ? 'Confirming…' : `Confirm ${selected.size} row${selected.size === 1 ? '' : 's'}`}
          </button>
        )}
        <button type="button" className="btn" onClick={onStartOver} disabled={submit.isPending}>
          {done ? 'Import more' : 'Discard preview'}
        </button>
      </div>
    </div>
  );
}
