import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { gmailApi, queryKeys } from '../api/endpoints';
import { ProblemAlert } from '../components/ProblemAlert';
import { SettingsNav } from '../components/SettingsNav';
import { formatInstant } from '../lib/dates';
import { ApiError } from '../lib/problem';

function isDisabled(error: unknown): boolean {
  return error instanceof ApiError && error.status === 503;
}

/** 403 on connect/disconnect means a token was used: managing the mailbox link is for the signed-in user only. */
function gmailError(error: unknown): unknown {
  if (error instanceof ApiError && error.status === 403) {
    return new ApiError({
      status: 403,
      title: 'Needs a signed-in session',
      detail: 'Only you, signed in to the Centsible app, can connect or disconnect Gmail. Personal access tokens cannot.',
    });
  }
  return error;
}

function DisabledNotice() {
  return (
    <div className="alert alert-info">
      <p className="alert-title">Gmail import isn&apos;t enabled</p>
      <p>This Centsible server has not been set up for Gmail. You can still import CSV and PDF statements.</p>
    </div>
  );
}

/** Only follow a consent URL that is a plain https link (never javascript: or a relative path). */
function safeExternalUrl(url: string): string | null {
  try {
    const parsed = new URL(url);
    return parsed.protocol === 'https:' ? parsed.toString() : null;
  } catch {
    return null;
  }
}

export function GmailPage() {
  const queryClient = useQueryClient();
  const [confirmDisconnect, setConfirmDisconnect] = useState(false);
  const status = useQuery({ queryKey: queryKeys.gmailStatus, queryFn: gmailApi.status });
  const refresh = () => void queryClient.invalidateQueries({ queryKey: queryKeys.gmailStatus });

  const connect = useMutation({
    mutationFn: async () => {
      const url = safeExternalUrl((await gmailApi.connect()).authorizationUrl);
      if (!url) throw new ApiError({ status: -1, title: 'Unexpected response', detail: 'The server returned an invalid Google sign-in link.' });
      return url;
    },
    onSuccess: (url) => window.location.assign(url),
  });
  const disconnect = useMutation({
    mutationFn: gmailApi.disconnect,
    onSuccess: () => {
      setConfirmDisconnect(false);
      refresh();
    },
  });
  const sync = useMutation({
    mutationFn: gmailApi.sync,
    onSuccess: () => {
      refresh();
      void queryClient.invalidateQueries({ queryKey: queryKeys.pendingEmails });
    },
  });

  const data = status.data;
  const disabled = (data && !data.enabled) || isDisabled(status.error) || isDisabled(connect.error) || isDisabled(sync.error);

  return (
    <section aria-labelledby="gmail-title">
      <h1 id="gmail-title">Settings: Gmail</h1>
      <SettingsNav />
      <p className="muted">
        Connect Gmail with read-only access so Centsible can pick up bank alert emails. Alerts wait for you on the{' '}
        <Link to="/import?tab=email">Import</Link> page; nothing is recorded until you preview and confirm them.
      </p>
      {status.isPending && <p role="status">Loading…</p>}
      {disabled ? (
        <DisabledNotice />
      ) : (
        <>
          <ProblemAlert error={status.error} />
          {data && (
            <div className="card stack">
              <dl className="detail-list">
                <dt>Status</dt>
                <dd>
                  {data.connected ? (
                    <span className="badge badge-tone-ok">Connected</span>
                  ) : (
                    <span className="badge badge-tone-neutral">Not connected</span>
                  )}
                </dd>
                {data.connected && (
                  <>
                    <dt>Connected</dt>
                    <dd>{formatInstant(data.connectedAt)}</dd>
                    <dt>Last checked for alerts</dt>
                    <dd>{data.lastFetchedAt ? formatInstant(data.lastFetchedAt) : 'Not yet'}</dd>
                  </>
                )}
              </dl>
              <ProblemAlert error={gmailError(connect.error ?? disconnect.error ?? sync.error)} />
              {sync.data && (
                <p className="alert alert-success" role="status">
                  {sync.data.queued} new alert{sync.data.queued === 1 ? '' : 's'} waiting, {sync.data.alreadyQueued} already waiting,{' '}
                  {sync.data.unreadable} email{sync.data.unreadable === 1 ? '' : 's'} could not be read.{' '}
                  <Link to="/import?tab=email">Review alerts</Link>
                </p>
              )}
              {!data.connected && (
                <>
                  <p className="muted small">
                    You will go to Google to allow access. Because Centsible keeps your session in memory only, you will be asked to
                    sign in again when you come back.
                  </p>
                  <div className="button-row">
                    <button type="button" className="btn btn-primary" onClick={() => connect.mutate()} disabled={connect.isPending}>
                      {connect.isPending ? 'Opening Google…' : 'Connect Gmail'}
                    </button>
                  </div>
                </>
              )}
              {data.connected && (
                <div className="button-row">
                  <button type="button" className="btn btn-primary" onClick={() => sync.mutate()} disabled={sync.isPending}>
                    {sync.isPending ? 'Checking…' : 'Check for new alerts now'}
                  </button>
                  {confirmDisconnect ? (
                    <>
                      <button type="button" className="btn btn-danger" onClick={() => disconnect.mutate()} disabled={disconnect.isPending}>
                        {disconnect.isPending ? 'Disconnecting…' : 'Confirm disconnect'}
                      </button>
                      <button type="button" className="btn" onClick={() => setConfirmDisconnect(false)}>
                        Keep connected
                      </button>
                    </>
                  ) : (
                    <button type="button" className="btn btn-danger-outline" onClick={() => setConfirmDisconnect(true)}>
                      Disconnect Gmail
                    </button>
                  )}
                </div>
              )}
            </div>
          )}
        </>
      )}
    </section>
  );
}

/**
 * Google returns here with `code` and `state`. They are read once, removed from the address bar, and posted to the
 * API a single time (the ref guards against React's development double-mount).
 */
export function GmailCallbackPage() {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [captured] = useState(() => ({
    code: params.get('code'),
    state: params.get('state'),
    denied: params.get('error'),
  }));
  const sent = useRef(false);
  const complete = useMutation({
    mutationFn: ({ code, state }: { code: string; state: string }) => gmailApi.completeConnect(code, state),
    onSuccess: (status) => {
      queryClient.setQueryData(queryKeys.gmailStatus, status);
    },
  });

  useEffect(() => {
    if (params.size > 0) setParams({}, { replace: true });
  }, [params, setParams]);

  useEffect(() => {
    if (sent.current || !captured.code || !captured.state) return;
    sent.current = true;
    complete.mutate({ code: captured.code, state: captured.state });
  }, [captured, complete]);

  const missing = !captured.denied && (!captured.code || !captured.state);
  return (
    <section aria-labelledby="gmail-callback-title">
      <h1 id="gmail-callback-title">Connecting Gmail</h1>
      {captured.denied && (
        <div className="alert alert-info">
          <p className="alert-title">Gmail was not connected</p>
          <p>Access was not granted on Google&apos;s page. You can try again from settings.</p>
        </div>
      )}
      {missing && (
        <div className="alert alert-error" role="alert">
          <p className="alert-title">Nothing to finish</p>
          <p>This page is opened by Google after you allow access. Start again from settings.</p>
        </div>
      )}
      {complete.isPending && <p role="status">Finishing the connection…</p>}
      {complete.isSuccess && (
        <p className="alert alert-success" role="status">
          Gmail is connected. New bank alerts will appear on the Import page for you to review.
        </p>
      )}
      {isDisabled(complete.error) ? <DisabledNotice /> : <ProblemAlert error={gmailError(complete.error)} />}
      <div className="button-row">
        <button type="button" className="btn btn-primary" onClick={() => void navigate('/settings/gmail')}>
          Back to Gmail settings
        </button>
      </div>
    </section>
  );
}
