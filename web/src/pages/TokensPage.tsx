import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState, type FormEvent } from 'react';
import { queryKeys, tokensApi } from '../api/endpoints';
import { ALL_SCOPES, type CreatedTokenResponse, type CreateTokenRequest, type TokenSummaryResponse } from '../api/types';
import { CopyButton } from '../components/CopyButton';
import { SelectField, TextField } from '../components/Field';
import { ProblemAlert } from '../components/ProblemAlert';
import { mergeFieldErrors } from '../lib/problem';
import { SettingsNav } from '../components/SettingsNav';
import { formatInstant, isPast } from '../lib/dates';

const SCOPE_DESCRIPTIONS: Record<string, string> = {
  'txn:read': 'Read accounts and transactions',
  'txn:write': 'Add and edit transactions',
  'budget:read': 'Read budgets',
  'budget:write': 'Change budgets',
  'plan:write': 'Propose plans',
  'import:run': 'Import statements',
  'loan:read': 'Read loans and EMIs',
  'deals:search': 'Search for deals',
};

const EXPIRY_OPTIONS = [7, 30, 90, 180, 365];

/** Shows the raw token exactly once. It lives only in this component's state and is dropped on dismiss. */
function NewTokenPanel({ created, onDismiss }: { created: CreatedTokenResponse; onDismiss: () => void }) {
  const headingRef = useRef<HTMLHeadingElement>(null);
  useEffect(() => headingRef.current?.focus(), []);
  return (
    <div className="card token-once" role="region" aria-labelledby="new-token-title">
      <h2 id="new-token-title" ref={headingRef} tabIndex={-1}>
        Copy your new token now
      </h2>
      <p className="alert alert-warn">
        This is the only time the token “{created.name}” will be shown. Store it somewhere safe, such as a password
        manager. Anyone with it can act on your data within its scopes until {formatInstant(created.expiresAt)}.
      </p>
      <label htmlFor="new-token-value">Token</label>
      <div className="token-value-row">
        <input id="new-token-value" className="token-value" readOnly value={created.token} onFocus={(e) => e.target.select()} spellCheck={false} autoComplete="off" />
        <CopyButton value={created.token} />
      </div>
      <p className="muted small">Scopes: {created.scopes.join(', ')}</p>
      <button type="button" className="btn btn-primary" onClick={onDismiss}>
        I have saved it
      </button>
    </div>
  );
}

function CreateTokenForm({ onCreated }: { onCreated: (t: CreatedTokenResponse) => void }) {
  const queryClient = useQueryClient();
  const [name, setName] = useState('');
  const [scopes, setScopes] = useState<Set<string>>(new Set(['txn:read']));
  const [expires, setExpires] = useState('30');
  const [clientErrors, setErrors] = useState<Record<string, string>>({});

  const create = useMutation({
    mutationFn: (body: CreateTokenRequest) => tokensApi.create(body),
    // The response holds the raw token: drop it from the mutation cache as soon as this form unmounts.
    gcTime: 0,
    onSuccess: (created) => {
      setName('');
      void queryClient.invalidateQueries({ queryKey: queryKeys.tokens });
      onCreated(created);
    },
  });
  const errors = mergeFieldErrors(clientErrors, create.error, { name: 'name', scopes: 'scopes' });

  function toggle(scope: string) {
    setScopes((prev) => {
      const next = new Set(prev);
      if (next.has(scope)) next.delete(scope);
      else next.add(scope);
      return next;
    });
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!name.trim()) next.name = 'Give the token a name, e.g. “Laptop scripts”.';
    if (scopes.size === 0) next.scopes = 'Choose at least one scope.';
    setErrors(next);
    if (Object.keys(next).length > 0) return;
    create.mutate({
      name: name.trim(),
      scopes: ALL_SCOPES.filter((s) => scopes.has(s)),
      expiresInDays: Number.parseInt(expires, 10),
    });
  }

  return (
    <form className="card form-grid" onSubmit={onSubmit} noValidate aria-labelledby="new-token-form-title">
      <h2 id="new-token-form-title" className="span-all">
        Create a personal access token
      </h2>
      <TextField label="Name" value={name} onChange={(e) => setName(e.target.value)} error={errors.name} maxLength={100} autoComplete="off" />
      <SelectField label="Expires in" value={expires} onChange={(e) => setExpires(e.target.value)}>
        {EXPIRY_OPTIONS.map((d) => (
          <option key={d} value={d}>
            {d} days
          </option>
        ))}
      </SelectField>
      <fieldset className="span-all" aria-describedby={errors.scopes ? 'scopes-error' : undefined}>
        <legend>Scopes</legend>
        <p className="field-hint">Grant only what the tool needs. Tokens can never manage other tokens.</p>
        <div className="scope-grid">
          {ALL_SCOPES.map((scope) => (
            <label key={scope} className="checkbox">
              <input type="checkbox" checked={scopes.has(scope)} onChange={() => toggle(scope)} />
              <span>
                <code>{scope}</code> <span className="muted">{SCOPE_DESCRIPTIONS[scope]}</span>
              </span>
            </label>
          ))}
        </div>
        {errors.scopes && (
          <p id="scopes-error" className="field-error">
            {errors.scopes}
          </p>
        )}
      </fieldset>
      <div className="span-all">
        <ProblemAlert error={create.error} inlineFields={['name', 'scopes']} />
        <button type="submit" className="btn btn-primary" disabled={create.isPending}>
          {create.isPending ? 'Creating…' : 'Create token'}
        </button>
      </div>
    </form>
  );
}

function tokenStatus(token: TokenSummaryResponse): string {
  if (token.revoked) return 'Revoked';
  if (isPast(token.expiresAt)) return 'Expired';
  return 'Active';
}

function TokenRow({ token }: { token: TokenSummaryResponse }) {
  const queryClient = useQueryClient();
  const revoke = useMutation({
    mutationFn: () => tokensApi.revoke(token.id),
    onSuccess: () => void queryClient.invalidateQueries({ queryKey: queryKeys.tokens }),
  });
  const status = tokenStatus(token);
  return (
    <tr>
      <td>{token.name}</td>
      <td>{token.scopes.join(', ')}</td>
      <td className="nowrap">{formatInstant(token.expiresAt)}</td>
      <td className="nowrap">{token.lastUsedAt ? formatInstant(token.lastUsedAt) : 'Never'}</td>
      <td>
        <span className={`badge ${status === 'Active' ? 'badge-ok' : 'badge-warn'}`}>{status}</span>
      </td>
      <td>
        {status === 'Active' && (
          <button
            type="button"
            className="btn btn-danger-outline"
            disabled={revoke.isPending}
            onClick={() => {
              if (window.confirm(`Revoke the token “${token.name}”? Anything using it will stop working.`)) revoke.mutate();
            }}
          >
            Revoke<span className="visually-hidden"> {token.name}</span>
          </button>
        )}
        <ProblemAlert error={revoke.error} />
      </td>
    </tr>
  );
}

export function TokensPage() {
  const tokens = useQuery({ queryKey: queryKeys.tokens, queryFn: tokensApi.list });
  const [created, setCreated] = useState<CreatedTokenResponse | null>(null);

  return (
    <section aria-labelledby="tokens-title">
      <h1 id="tokens-title">Settings: personal access tokens</h1>
      <SettingsNav />
      <p className="muted">
        Tokens let scripts and external tools read or propose changes with limited scopes. They can never move money.
      </p>
      {created ? <NewTokenPanel created={created} onDismiss={() => setCreated(null)} /> : <CreateTokenForm onCreated={setCreated} />}
      <div className="card">
        <h2>Your tokens</h2>
        <ProblemAlert error={tokens.error} />
        {tokens.isPending && <p role="status">Loading tokens…</p>}
        {tokens.data && tokens.data.length === 0 && <p>No tokens yet.</p>}
        {tokens.data && tokens.data.length > 0 && (
          <div className="table-wrap" role="region" aria-label="Personal access tokens" tabIndex={0}>
            <table>
              <thead>
                <tr>
                  <th scope="col">Name</th>
                  <th scope="col">Scopes</th>
                  <th scope="col">Expires</th>
                  <th scope="col">Last used</th>
                  <th scope="col">Status</th>
                  <th scope="col">
                    <span className="visually-hidden">Actions</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {tokens.data.map((t) => (
                  <TokenRow key={t.id} token={t} />
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </section>
  );
}
