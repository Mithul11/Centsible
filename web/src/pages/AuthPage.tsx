import { useMutation } from '@tanstack/react-query';
import { useRef, useState, type FormEvent } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router';
import { authApi } from '../api/endpoints';
import { session } from '../api/session';
import { useSignedIn } from '../auth/useSession';
import { TextField } from '../components/Field';
import { ProblemAlert } from '../components/ProblemAlert';

const MIN_PASSWORD = 12;
const MAX_PASSWORD = 128;

function redirectTarget(state: unknown): string {
  const from = (state as { from?: unknown } | null)?.from;
  return typeof from === 'string' && from.startsWith('/') && !from.startsWith('//') ? from : '/accounts';
}

/** Login and signup share one form. Signup creates the account and then signs in with the same credentials. */
export function AuthPage({ mode }: { mode: 'login' | 'signup' }) {
  const signedIn = useSignedIn();
  const navigate = useNavigate();
  const location = useLocation();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const target = redirectTarget(location.state);
  // If signup succeeded but the follow-up login failed, a retry only signs in (signup again would be a 409).
  const signedUpEmail = useRef<string | null>(null);

  const submit = useMutation({
    mutationFn: async () => {
      if (mode === 'signup' && signedUpEmail.current !== email.trim()) {
        await authApi.signup(email.trim(), password);
        signedUpEmail.current = email.trim();
      }
      await authApi.login(email.trim(), password);
    },
    onSuccess: () => {
      setPassword('');
      setConfirm('');
      void navigate(target, { replace: true });
    },
  });

  if (signedIn && !submit.isPending) {
    return <Navigate to={target} replace />;
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    const next: Record<string, string> = {};
    if (!/^\S+@\S+\.\S+$/.test(email.trim())) next.email = 'Enter a valid email address.';
    if (mode === 'signup') {
      if (password.length < MIN_PASSWORD || password.length > MAX_PASSWORD) {
        next.password = `Use ${MIN_PASSWORD} to ${MAX_PASSWORD} characters.`;
      }
      if (confirm !== password) next.confirm = 'The passwords do not match.';
    } else if (!password) {
      next.password = 'Enter your password.';
    }
    setErrors(next);
    if (Object.keys(next).length === 0) submit.mutate();
  }

  const isSignup = mode === 'signup';
  const title = isSignup ? 'Create your Centsible account' : 'Sign in to Centsible';
  const expired = !isSignup && session.endedBecauseExpired();

  return (
    <main id="main" className="auth-page">
      <section className="card auth-card" aria-labelledby="auth-title">
        <p className="brand">Centsible</p>
        <h1 id="auth-title">{title}</h1>
        {expired && (
          <p className="alert alert-info" role="status">
            Your session ended. Please sign in again.
          </p>
        )}
        <form onSubmit={onSubmit} noValidate>
          <TextField
            label="Email"
            type="email"
            autoComplete="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            error={errors.email}
            maxLength={320}
            required
          />
          <TextField
            label="Password"
            type="password"
            autoComplete={isSignup ? 'new-password' : 'current-password'}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            error={errors.password}
            hint={isSignup ? `At least ${MIN_PASSWORD} characters.` : undefined}
            maxLength={MAX_PASSWORD}
            required
          />
          {isSignup && (
            <TextField
              label="Confirm password"
              type="password"
              autoComplete="new-password"
              value={confirm}
              onChange={(e) => setConfirm(e.target.value)}
              error={errors.confirm}
              maxLength={MAX_PASSWORD}
              required
            />
          )}
          <ProblemAlert error={submit.error} />
          <button type="submit" className="btn btn-primary btn-block" disabled={submit.isPending}>
            {submit.isPending ? 'Please wait…' : isSignup ? 'Create account' : 'Sign in'}
          </button>
        </form>
        <p className="auth-switch">
          {isSignup ? (
            <>
              Already have an account? <Link to="/login">Sign in</Link>
            </>
          ) : (
            <>
              New to Centsible? <Link to="/signup">Create an account</Link>
            </>
          )}
        </p>
        <p className="muted small">You stay signed in only while this tab is open; reloading signs you out.</p>
      </section>
    </main>
  );
}
