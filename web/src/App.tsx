import { QueryClient, QueryClientProvider, useQueryClient } from '@tanstack/react-query';
import { lazy, Suspense, useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { RequireAuth } from './auth/RequireAuth';
import { useSignedIn } from './auth/useSession';
import { Layout } from './components/Layout';
import { ImportPage } from './import/ImportPage';
import { ApiError } from './lib/problem';
import { AccountsPage } from './pages/AccountsPage';
import { AuthPage } from './pages/AuthPage';
import { BudgetsPage } from './pages/BudgetsPage';
import { CategoriesPage } from './pages/CategoriesPage';
import { ComingSoonPage } from './pages/ComingSoonPage';
import { HomePage } from './pages/HomePage';
import { LoanDetailPage } from './pages/LoanDetailPage';
import { LoansPage } from './pages/LoansPage';
import { PlansPage } from './pages/PlansPage';
import { TokensPage } from './pages/TokensPage';
import { TransactionDetailPage } from './pages/TransactionDetailPage';
import { TransactionsPage } from './pages/TransactionsPage';

// The MAB page carries the charting library; load it only when opened.
const MabPage = lazy(() => import('./pages/MabPage').then((m) => ({ default: m.MabPage })));

function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        // Client errors (4xx) will not fix themselves; retry only network and server errors, once.
        retry: (failureCount, error) =>
          failureCount < 1 && !(error instanceof ApiError && error.status >= 400 && error.status < 500),
        refetchOnWindowFocus: false,
        staleTime: 30_000,
      },
      mutations: { retry: false },
    },
  });
}

/** Drops all cached user data when the session ends (sign-out or failed refresh). */
function ClearCacheOnSignOut() {
  const signedIn = useSignedIn();
  const queryClient = useQueryClient();
  useEffect(() => {
    if (!signedIn) queryClient.clear();
  }, [signedIn, queryClient]);
  return null;
}

const SOON: { path: string; title: string; description: string }[] = [
  { path: 'chat', title: 'Chat', description: 'Ask questions about your money. Replies stream in and only use numbers computed by Centsible.' },
  { path: 'month-end', title: 'Month-end review', description: 'A summary of the month with what went well and what to adjust.' },
];

export function App() {
  const [queryClient] = useState(createQueryClient);
  return (
    <QueryClientProvider client={queryClient}>
      <ClearCacheOnSignOut />
      <BrowserRouter>
        <Routes>
          <Route path="/login" element={<AuthPage mode="login" />} />
          <Route path="/signup" element={<AuthPage mode="signup" />} />
          <Route
            element={
              <RequireAuth>
                <Layout />
              </RequireAuth>
            }
          >
            <Route index element={<Navigate to="/home" replace />} />
            <Route path="home" element={<HomePage />} />
            <Route path="budgets" element={<BudgetsPage />} />
            <Route path="loans" element={<LoansPage />} />
            <Route path="loans/:id" element={<LoanDetailPage />} />
            <Route
              path="mab"
              element={
                <Suspense fallback={<p role="status">Loading…</p>}>
                  <MabPage />
                </Suspense>
              }
            />
            <Route path="plans" element={<PlansPage />} />
            <Route path="accounts" element={<AccountsPage />} />
            <Route path="transactions" element={<TransactionsPage />} />
            <Route path="transactions/:id" element={<TransactionDetailPage />} />
            <Route path="import" element={<ImportPage />} />
            <Route path="categories" element={<CategoriesPage />} />
            <Route path="settings" element={<Navigate to="/settings/tokens" replace />} />
            <Route path="settings/tokens" element={<TokensPage />} />
            {SOON.map((s) => (
              <Route key={s.path} path={s.path} element={<ComingSoonPage title={s.title} description={s.description} />} />
            ))}
            <Route path="*" element={<ComingSoonPage title="Page not found" description="There is nothing at this address." />} />
          </Route>
        </Routes>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
