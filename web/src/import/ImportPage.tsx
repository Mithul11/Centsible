import { useMutation, useQuery } from '@tanstack/react-query';
import { useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { Link, useSearchParams } from 'react-router';
import { accountsApi, importApi, queryKeys } from '../api/endpoints';
import type { AccountResponse, ConfirmRowRequest, ManualRowRequest, PreviewResponse, TransactionDirection } from '../api/types';
import { AmountField, SelectField, TextField } from '../components/Field';
import { ProblemAlert } from '../components/ProblemAlert';
import { todayInIndia } from '../lib/dates';
import { entriesConfirmKey, statementConfirmKey } from '../lib/idempotency';
import { IMPORT_AMOUNT, normalizeAmountInput, validateAmount } from '../lib/money';
import { EmailAlertsImport } from './EmailAlertsImport';
import { PreviewReview } from './PreviewReview';

const MAX_FILE_BYTES = 1024 * 1024;
const MAX_CHAT_LENGTH = 200;

type Tab = 'statement' | 'email' | 'chat' | 'manual';
const TABS: { id: Tab; label: string }[] = [
  { id: 'statement', label: 'Statement (CSV or PDF)' },
  { id: 'email', label: 'Bank email alerts' },
  { id: 'chat', label: 'Quick entry' },
  { id: 'manual', label: 'Manual entry' },
];
const isTab = (v: string | null): v is Tab => TABS.some((t) => t.id === v);

// ---------------------------------------------------------------- statement upload

function StatementImport({ account }: { account: AccountResponse }) {
  const formats = useQuery({ queryKey: queryKeys.formats, queryFn: importApi.formats, staleTime: 10 * 60_000 });
  const [file, setFile] = useState<File | null>(null);
  const [format, setFormat] = useState('');
  const [fileError, setFileError] = useState<string | null>(null);
  const [preview, setPreview] = useState<{ data: PreviewResponse; bytes: ArrayBuffer } | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  // The PDF password is an uncontrolled input read once at submit and cleared straight away. It is never put in
  // React state, the mutation's variables (which TanStack Query keeps), storage, a URL or a log.
  const passwordInput = useRef<HTMLInputElement>(null);
  const isPdf = file !== null && (file.type === 'application/pdf' || /\.pdf$/i.test(file.name));

  const previewMutation = useMutation({
    mutationFn: async (f: File) => {
      const bytes = await f.arrayBuffer();
      const field = passwordInput.current;
      const password = field && isPdf ? field.value || undefined : undefined;
      if (field) field.value = '';
      const data = await importApi.previewStatement(f, account.id, format || undefined, password);
      return { data, bytes };
    },
    onSuccess: setPreview,
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!file) {
      setFileError('Choose a CSV or PDF statement file.');
      return;
    }
    if (file.size === 0) {
      setFileError('The file is empty.');
      return;
    }
    if (file.size > MAX_FILE_BYTES) {
      setFileError('The file is larger than 1 MiB.');
      return;
    }
    setFileError(null);
    previewMutation.mutate(file);
  }

  function startOver() {
    setPreview(null);
    setFile(null);
    previewMutation.reset();
    if (fileInput.current) fileInput.current.value = '';
  }

  if (preview) {
    return (
      <PreviewReview
        preview={preview.data}
        onStartOver={startOver}
        confirm={async (rows: ConfirmRowRequest[]) => {
          const body = { accountId: account.id, rows };
          // Same file + same selection = same key, so a double-click or retry can never post twice.
          const key = await statementConfirmKey(preview.bytes, body);
          const source = preview.data.source === 'PDF' ? 'PDF' : 'CSV';
          return importApi.confirmStatement({ ...body, source }, key);
        }}
      />
    );
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-label="Upload a statement">
      <div className="field">
        <label htmlFor="statement-file">Statement file (CSV or PDF, up to 1 MiB)</label>
        <input
          id="statement-file"
          ref={fileInput}
          type="file"
          accept=".csv,text/csv,.pdf,application/pdf"
          onChange={(e) => setFile(e.target.files?.[0] ?? null)}
          aria-invalid={fileError ? true : undefined}
          aria-describedby={fileError ? 'statement-file-error' : undefined}
        />
        {fileError && (
          <p id="statement-file-error" className="field-error">
            {fileError}
          </p>
        )}
      </div>
      <div className="field">
        <label htmlFor="statement-password">PDF password (optional)</label>
        <input
          id="statement-password"
          ref={passwordInput}
          type="password"
          autoComplete="off"
          spellCheck={false}
          aria-describedby="statement-password-hint"
          disabled={file !== null && !isPdf}
        />
        <p id="statement-password-hint" className="field-hint">
          Only for password-protected PDF statements. It is used once to open the file and never stored; you will need to type it again
          for another preview.
        </p>
      </div>
      <SelectField label="Bank format" value={format} onChange={(e) => setFormat(e.target.value)} hint="Leave on auto-detect unless the format is not recognised.">
        <option value="">Auto-detect</option>
        {(formats.data ?? []).map((f) => (
          <option key={f.id} value={f.id}>
            {f.name}
          </option>
        ))}
      </SelectField>
      <div className="span-all">
        <ProblemAlert error={formats.error ?? previewMutation.error} />
        <button type="submit" className="btn btn-primary" disabled={previewMutation.isPending}>
          {previewMutation.isPending ? 'Reading…' : 'Preview'}
        </button>
      </div>
    </form>
  );
}

// ---------------------------------------------------------------- chat-style entry

function ChatEntry({ account }: { account: AccountResponse }) {
  const [text, setText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [preview, setPreview] = useState<{ data: PreviewResponse; nonce: string } | null>(null);

  const previewMutation = useMutation({
    mutationFn: (t: string) => importApi.previewChat(account.id, t),
    onSuccess: (data) => setPreview({ data, nonce: crypto.randomUUID() }),
  });

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const t = text.trim();
    if (!t) {
      setError('Describe the transaction, e.g. “spent 60 on auto”.');
      return;
    }
    setError(null);
    previewMutation.mutate(t);
  }

  if (preview) {
    return (
      <PreviewReview
        preview={preview.data}
        onStartOver={() => {
          setPreview(null);
          setText('');
          previewMutation.reset();
        }}
        confirm={async (rows) => {
          const body = { accountId: account.id, source: 'CHAT' as const, rows };
          return importApi.confirmEntries(body, await entriesConfirmKey(preview.nonce, body));
        }}
      />
    );
  }

  return (
    <form className="card stack" onSubmit={onSubmit} noValidate aria-label="Quick entry">
      <TextField
        label="What did you spend or receive?"
        value={text}
        onChange={(e) => setText(e.target.value)}
        maxLength={MAX_CHAT_LENGTH}
        error={error}
        hint={`For example “spent 60 on auto” or “got 50000 salary”. Up to ${MAX_CHAT_LENGTH} characters. You will see a preview before anything is saved.`}
        autoComplete="off"
      />
      <ProblemAlert error={previewMutation.error} />
      <div>
        <button type="submit" className="btn btn-primary" disabled={previewMutation.isPending}>
          {previewMutation.isPending ? 'Reading…' : 'Preview'}
        </button>
      </div>
    </form>
  );
}

// ---------------------------------------------------------------- manual entry

interface ManualDraft {
  key: number;
  date: string;
  amount: string;
  direction: TransactionDirection;
  description: string;
  reference: string;
}

let draftSeq = 0;
const newDraft = (): ManualDraft => ({
  key: ++draftSeq,
  date: todayInIndia(),
  amount: '',
  direction: 'DEBIT',
  description: '',
  reference: '',
});

function ManualEntry({ account }: { account: AccountResponse }) {
  const [drafts, setDrafts] = useState<ManualDraft[]>(() => [newDraft()]);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [preview, setPreview] = useState<{ data: PreviewResponse; nonce: string } | null>(null);

  const previewMutation = useMutation({
    mutationFn: (rows: ManualRowRequest[]) => importApi.previewManual(account.id, rows),
    onSuccess: (data) => setPreview({ data, nonce: crypto.randomUUID() }),
  });

  function update(key: number, patch: Partial<ManualDraft>) {
    setDrafts((list) => list.map((d) => (d.key === key ? { ...d, ...patch } : d)));
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    for (const d of drafts) {
      const amountError = validateAmount(d.amount, IMPORT_AMOUNT, { required: true, positive: true });
      if (amountError) next[`${d.key}-amount`] = amountError;
      if (!d.date) next[`${d.key}-date`] = 'Choose a date.';
      if (!d.description.trim()) next[`${d.key}-description`] = 'Enter a description.';
    }
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    previewMutation.mutate(
      drafts.map((d) => {
        const row: ManualRowRequest = {
          date: d.date,
          amount: normalizeAmountInput(d.amount),
          direction: d.direction,
          description: d.description.trim(),
        };
        if (d.reference.trim()) row.reference = d.reference.trim();
        return row;
      }),
    );
  }

  if (preview) {
    return (
      <PreviewReview
        preview={preview.data}
        onStartOver={() => {
          setPreview(null);
          setDrafts([newDraft()]);
          previewMutation.reset();
        }}
        confirm={async (rows) => {
          const body = { accountId: account.id, source: 'MANUAL' as const, rows };
          return importApi.confirmEntries(body, await entriesConfirmKey(preview.nonce, body));
        }}
      />
    );
  }

  return (
    <form className="card stack" onSubmit={onSubmit} noValidate aria-label="Manual entry">
      {drafts.map((d, i) => (
        <fieldset key={d.key} className="manual-row">
          <legend>Entry {i + 1}</legend>
          <TextField label="Date" type="date" value={d.date} onChange={(e) => update(d.key, { date: e.target.value })} error={errors[`${d.key}-date`]} />
          <AmountField
            label={`Amount (${account.currency})`}
            value={d.amount}
            onChange={(e) => update(d.key, { amount: e.target.value })}
            error={errors[`${d.key}-amount`]}
            hint="Up to 2 decimal places."
          />
          <SelectField label="Direction" value={d.direction} onChange={(e) => update(d.key, { direction: e.target.value as TransactionDirection })}>
            <option value="DEBIT">Money out (spent)</option>
            <option value="CREDIT">Money in (received)</option>
          </SelectField>
          <TextField
            label="Description"
            value={d.description}
            onChange={(e) => update(d.key, { description: e.target.value })}
            error={errors[`${d.key}-description`]}
            maxLength={500}
          />
          <TextField label="Reference (optional)" value={d.reference} onChange={(e) => update(d.key, { reference: e.target.value })} maxLength={100} />
          {drafts.length > 1 && (
            <button type="button" className="btn btn-danger-outline" onClick={() => setDrafts((list) => list.filter((x) => x.key !== d.key))}>
              Remove entry {i + 1}
            </button>
          )}
        </fieldset>
      ))}
      <div className="button-row">
        <button type="button" className="btn" onClick={() => setDrafts((list) => [...list, newDraft()])}>
          Add another entry
        </button>
      </div>
      <ProblemAlert error={previewMutation.error} />
      <div>
        <button type="submit" className="btn btn-primary" disabled={previewMutation.isPending}>
          {previewMutation.isPending ? 'Checking…' : 'Preview'}
        </button>
      </div>
    </form>
  );
}

// ---------------------------------------------------------------- page

export function ImportPage() {
  const accounts = useQuery({ queryKey: queryKeys.accounts, queryFn: accountsApi.list });
  const [accountId, setAccountId] = useState('');
  const [params] = useSearchParams();
  const initialTab = params.get('tab');
  const [tab, setTab] = useState<Tab>(isTab(initialTab) ? initialTab : 'statement');
  const tabIds = useId();
  const tabRefs = useRef<Record<Tab, HTMLButtonElement | null>>({ statement: null, email: null, chat: null, manual: null });

  const list = accounts.data ?? [];
  const account = list.find((a) => a.id === accountId) ?? list[0];

  function onTabKey(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    let next = index;
    if (event.key === 'ArrowRight') next = (index + 1) % TABS.length;
    else if (event.key === 'ArrowLeft') next = (index - 1 + TABS.length) % TABS.length;
    else if (event.key === 'Home') next = 0;
    else if (event.key === 'End') next = TABS.length - 1;
    else return;
    event.preventDefault();
    const target = TABS[next];
    if (target) {
      setTab(target.id);
      tabRefs.current[target.id]?.focus();
    }
  }

  return (
    <section aria-labelledby="import-title">
      <h1 id="import-title">Import transactions</h1>
      <p className="muted">Every import shows a preview first. Nothing is saved until you confirm.</p>
      <ProblemAlert error={accounts.error} />
      {accounts.isPending && <p role="status">Loading accounts…</p>}
      {accounts.data && list.length === 0 && (
        <p className="alert alert-info">
          Add an account first on the <Link to="/accounts">Accounts</Link> page.
        </p>
      )}
      {account && (
        <>
          <div className="card">
            <SelectField label="Import into account" value={account.id} onChange={(e) => setAccountId(e.target.value)}>
              {list.map((a) => (
                <option key={a.id} value={a.id}>
                  {a.name} ({a.currency})
                </option>
              ))}
            </SelectField>
          </div>
          <div role="tablist" aria-label="Import method" className="tabs">
            {TABS.map((t, i) => (
              <button
                key={t.id}
                ref={(el) => {
                  tabRefs.current[t.id] = el;
                }}
                type="button"
                role="tab"
                id={`${tabIds}-tab-${t.id}`}
                aria-selected={tab === t.id}
                aria-controls={`${tabIds}-panel-${t.id}`}
                tabIndex={tab === t.id ? 0 : -1}
                className={`tab ${tab === t.id ? 'tab-active' : ''}`}
                onClick={() => setTab(t.id)}
                onKeyDown={(e) => onTabKey(e, i)}
              >
                {t.label}
              </button>
            ))}
          </div>
          <div role="tabpanel" id={`${tabIds}-panel-${tab}`} aria-labelledby={`${tabIds}-tab-${tab}`}>
            {/* Keyed by account so switching account discards any open preview. */}
            {tab === 'statement' && <StatementImport key={account.id} account={account} />}
            {tab === 'email' && <EmailAlertsImport key={account.id} account={account} />}
            {tab === 'chat' && <ChatEntry key={account.id} account={account} />}
            {tab === 'manual' && <ManualEntry key={account.id} account={account} />}
          </div>
        </>
      )}
    </section>
  );
}
