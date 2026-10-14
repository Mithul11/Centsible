import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router';
import { authApi, queryKeys } from '../api/endpoints';
import { CategoryOptions } from './CategoryOptions';

interface NavItem {
  to: string;
  label: string;
  soon?: boolean;
}

const NAV: NavItem[] = [
  { to: '/home', label: 'Home' },
  { to: '/accounts', label: 'Accounts' },
  { to: '/transactions', label: 'Transactions' },
  { to: '/import', label: 'Import' },
  { to: '/categories', label: 'Categories' },
  { to: '/budgets', label: 'Budgets & goals' },
  { to: '/loans', label: 'Loans & EMIs' },
  { to: '/mab', label: 'Minimum balance' },
  { to: '/chat', label: 'Chat' },
  { to: '/plans', label: 'Plan review' },
  { to: '/proposals', label: 'Proposals' },
  { to: '/month-end', label: 'Month-end review' },
  { to: '/settings', label: 'Settings' },
];

export function Layout() {
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();
  const mainRef = useRef<HTMLElement>(null);
  const me = useQuery({ queryKey: queryKeys.me, queryFn: authApi.me, staleTime: 5 * 60_000 });

  const logout = useMutation({
    mutationFn: authApi.logout,
    onSettled: () => {
      queryClient.clear();
      void navigate('/login', { replace: true });
    },
  });

  // Move focus to the main region after navigation so keyboard and screen-reader users land on the new page.
  useEffect(() => {
    mainRef.current?.focus();
  }, [location.pathname]);

  return (
    <div className="app">
      <a href="#main" className="skip-link">
        Skip to content
      </a>
      <header className="app-header">
        <div className="brand">Centsible</div>
        <div className="header-user">
          {me.data && <span className="muted user-email">{me.data.email}</span>}
          <button type="button" className="btn" onClick={() => logout.mutate()} disabled={logout.isPending}>
            {logout.isPending ? 'Signing out…' : 'Sign out'}
          </button>
        </div>
      </header>
      <div className="app-body">
        <nav className="app-nav" aria-label="Main">
          <ul>
            {NAV.map((item) => (
              <li key={item.to}>
                <NavLink to={item.to} className={({ isActive }) => (isActive ? 'active' : undefined)}>
                  {item.label}
                  {item.soon && <span className="badge-soon">soon</span>}
                </NavLink>
              </li>
            ))}
          </ul>
        </nav>
        <main id="main" ref={mainRef} tabIndex={-1} className="app-main">
          <Outlet />
        </main>
        <CategoryOptions />
      </div>
    </div>
  );
}
