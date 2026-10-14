import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Link } from 'react-router';
import { emailImportApi, importApi, queryKeys } from '../api/endpoints';
import type { AccountResponse, EmailPreviewResponse, PendingEmailResponse, Uuid } from '../api/types';
import { Money } from '../components/Money';
import { ProblemAlert } from '../components/ProblemAlert';
import { formatInstant, formatLocalDate } from '../lib/dates';
import { statementConfirmKey } from '../lib/idempotency';
import { FLAG_LABELS } from '../lib/labels';
import { PreviewReview } from './PreviewReview';

const ALERT_KINDS: Record<string, string> = {
  DEBIT: 'Debit',
  CREDIT: 'Credit',
  EMI_DEBIT: 'EMI debit',
  BALANCE: 'Balance alert',
};

const isTransactionAlert = (item: PendingEmailResponse) => item.direction !== null && item.kind !== 'BALANCE';

/**
 * Bank alerts fetched from Gmail wait here until the user previews them against an account and confirms, exactly like
 * a statement. Nothing is recorded by fetching. Balance alerts are informational and can only be dismissed.
 */
export function EmailAlertsImport({ account }: { account: AccountResponse }) {
  const queryClient = useQueryClient();
  const pending = useQuery({ queryKey: queryKeys.pendingEmails, queryFn: emailImportApi.pending });
  const [selected, setSelected] = useState<Set<Uuid>>(() => new Set());
  const [confirmDismiss, setConfirmDismiss] = useState(false);
  const [preview, setPreview] = useState<EmailPreviewResponse | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const refreshPending = () => void queryClient.invalidateQueries({ queryKey: queryKeys.pendingEmails });

  const previewMutation = useMutation({
    mutationFn: (ids: Uuid[]) => emailImportApi.preview({ accountId: account.id, ids }),
    onSuccess: (data) => {
      setNotice(null);
      setPreview(data);
    },
  });
  const dismiss = useMutation({
    mutationFn: (ids: Uuid[]) => emailImportApi.dismiss(ids),
    onSuccess: (res) => {
      setNotice(`${res.dismissed} alert${res.dismissed === 1 ? '' : 's'} dismissed.`);
      setSelected(new Set());
      setConfirmDismiss(false);
      refreshPending();
    },
  });
  // After a confirm, the imported alerts are taken off the pending list so they are not offered again.
  const clearImported = useMutation({
    mutationFn: (ids: Uuid[]) => emailImportApi.dismiss(ids),
    onSettled: refreshPending,
  });

  const items = pending.data ?? [];
  const selectedItems = items.filter((i) => selected.has(i.id));
  const previewable = selectedItems.filter(isTransactionAlert);

  function toggle(id: Uuid) {
    setSelected((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }

  if (preview) {
    return (
      <div className="stack">
        <p className="muted">
          Previewing {preview.preview.rows.length} email alert{preview.preview.rows.length === 1 ? '' : 's'} as transactions of{' '}
          <strong>{account.name}</strong>. Make sure the alerts belong to this account.
        </p>
        <PreviewReview
          preview={preview.preview}
          onStartOver={() => {
            setPreview(null);
            setSelected(new Set());
            previewMutation.reset();
            clearImported.reset();
          }}
          confirm={async (rows) => {
            const body = { accountId: account.id, rows, source: 'EMAIL' as const };
            // Same pending alerts + same selection = same key, so a retry can never post twice.
            const key = await statementConfirmKey(new TextEncoder().encode(preview.pendingIds.join(',')), body);
            return importApi.confirmStatement(body, key);
          }}
          onConfirmed={(indices) => {
            const ids = indices.flatMap((i) => {
              const id = preview.pendingIds[i];
              return id ? [id] : [];
            });
            if (ids.length > 0) clearImported.mutate(ids);
          }}
        />
        {clearImported.isError && (
          <p className="alert alert-warn">
            The transactions were imported, but the alerts could not be removed from the pending list. Dismiss them yourself.
          </p>
        )}
      </div>
    );
  }

  return (
    <div className="card stack">
      <p className="muted">
        Bank alert emails fetched from Gmail wait here. Nothing is recorded until you preview them against an account and confirm.
        Connect Gmail or fetch new alerts in <Link to="/settings/gmail">Settings → Gmail</Link>.
      </p>
      {pending.isPending && <p role="status">Loading pending alerts…</p>}
      <ProblemAlert error={pending.error} />
      <div role="status">{notice && <p className="alert alert-success">{notice}</p>}</div>
      {pending.data && items.length === 0 && <p>No pending email alerts.</p>}
      {items.length > 0 && (
        <>
          <div className="button-row">
            <button type="button" className="btn" onClick={() => setSelected(new Set(items.map((i) => i.id)))}>
              Select all
            </button>
            <button type="button" className="btn" onClick={() => setSelected(new Set())}>
              Select none
            </button>
            <span className="muted" aria-live="polite">
              {selected.size} of {items.length} selected
            </span>
          </div>
          <div className="table-wrap" role="region" aria-label="Pending email alerts" tabIndex={0}>
            <table>
              <caption className="visually-hidden">Pending bank alert emails</caption>
              <thead>
                <tr>
                  <th scope="col">Select</th>
                  <th scope="col">Date</th>
                  <th scope="col">Alert</th>
                  <th scope="col">Description</th>
                  <th scope="col" className="num">
                    Amount
                  </th>
                  <th scope="col">Received</th>
                </tr>
              </thead>
              <tbody>
                {items.map((item) => {
                  const label = `${ALERT_KINDS[item.kind] ?? item.kind} from ${item.bank} on ${formatLocalDate(item.date)}`;
                  return (
                    <tr key={item.id} className={item.flags.length > 0 ? 'row-flagged' : undefined}>
                      <td>
                        <input type="checkbox" checked={selected.has(item.id)} onChange={() => toggle(item.id)} aria-label={`Select ${label}`} />
                      </td>
                      <td className="nowrap">{formatLocalDate(item.date)}</td>
                      <td>
                        {ALERT_KINDS[item.kind] ?? item.kind}
                        <span className="muted small block">
                          {item.bank}
                          {item.accountLast4 && `, account ending ${item.accountLast4}`}
                        </span>
                      </td>
                      <td className="description-cell">
                        <span className="untrusted-text">{item.description || '(no description)'}</span>
                        {item.reference && <span className="muted small block">Ref: {item.reference}</span>}
                        {item.flags.length > 0 && (
                          <ul className="flag-list" aria-label="Warnings">
                            {item.flags.map((f) => (
                              <li key={f}>⚠ {FLAG_LABELS[f] ?? f}</li>
                            ))}
                          </ul>
                        )}
                      </td>
                      <td className={`num ${item.direction === 'DEBIT' ? 'amount-out' : item.direction === 'CREDIT' ? 'amount-in' : ''}`}>
                        {item.direction && (
                          <>
                            <span className="visually-hidden">{item.direction === 'DEBIT' ? 'Money out' : 'Money in'} </span>
                            <span aria-hidden="true">{item.direction === 'DEBIT' ? '− ' : '+ '}</span>
                          </>
                        )}
                        {!item.direction && <span className="muted small">Balance </span>}
                        <Money amount={item.amount} currency={item.currency} />
                      </td>
                      <td className="nowrap small">{formatInstant(item.receivedAt)}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          {selectedItems.length > previewable.length && (
            <p className="muted small">Balance alerts are not transactions; they are left out of the preview and can only be dismissed.</p>
          )}
          <ProblemAlert error={previewMutation.error ?? dismiss.error} />
          <div className="button-row">
            <button
              type="button"
              className="btn btn-primary"
              disabled={previewable.length === 0 || previewMutation.isPending}
              onClick={() => previewMutation.mutate(previewable.map((i) => i.id))}
            >
              {previewMutation.isPending ? 'Preparing…' : `Preview ${previewable.length} as ${account.name} transactions`}
            </button>
            {confirmDismiss ? (
              <>
                <button
                  type="button"
                  className="btn btn-danger"
                  disabled={dismiss.isPending}
                  onClick={() => dismiss.mutate(selectedItems.map((i) => i.id))}
                >
                  {dismiss.isPending ? 'Dismissing…' : `Confirm dismiss ${selectedItems.length}`}
                </button>
                <button type="button" className="btn" onClick={() => setConfirmDismiss(false)}>
                  Keep
                </button>
              </>
            ) : (
              <button type="button" className="btn btn-danger-outline" disabled={selectedItems.length === 0} onClick={() => setConfirmDismiss(true)}>
                Dismiss selected
              </button>
            )}
          </div>
        </>
      )}
    </div>
  );
}
