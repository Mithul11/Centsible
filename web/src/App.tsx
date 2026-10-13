import { QueryClient, QueryClientProvider, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router';
import { RequireAuth } from './auth/RequireAuth';
import { useSignedIn } from './auth/useSession';
import { Layout } from './components/Layout';
import { ImportPage } from './import/ImportPage';
import { ApiError } from './lib/problem';
import { AccountsPage } from './pages/AccountsPage';
import { AuthPage } from './pages/AuthPage';
import { CategoriesPage } from './pages/CategoriesPage';
import { ComingSoonPage } from './pages/ComingSoonPage';
import { TokensPage } from './pages/TokensPage';
import { TransactionDetailPage } from './pages/TransactionDetailPage';
import { TransactionsPage } from './pages/TransactionsPage';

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
  { path: 'home', title: 'Home', description: 'Safe to spend today, budget progress and alerts.' },
  { path: 'budgets', title: 'Budgets & goals', description: 'Monthly budgets by category and savings goals.' },
  { path: 'loans', title: 'Loans & EMIs', description: 'Your loans, EMI schedules and the principal/interest split.' },
  { path: 'mab', title: 'Minimum balance', description: 'Monthly average balance for each account and what you need to keep.' },
  { path: 'chat', title: 'Chat', description: 'Ask questions about your money. Replies stream in and only use numbers computed by Centsible.' },
  { path: 'plans', title: 'Plan review', description: 'Plans proposed by the planner. Approve, edit or reject each one.' },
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
            <Route index element={<Navigate to="/accounts" replace />} />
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
