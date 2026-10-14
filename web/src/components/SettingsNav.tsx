import { NavLink } from 'react-router';

/** Sub-navigation shared by the settings pages. */
export function SettingsNav() {
  return (
    <nav aria-label="Settings" className="tabs settings-nav">
      <NavLink to="/settings/tokens" className={({ isActive }) => `tab ${isActive ? 'tab-active' : ''}`} end>
        Personal access tokens
      </NavLink>
      <NavLink to="/settings/gmail" className={({ isActive }) => `tab ${isActive ? 'tab-active' : ''}`}>
        Gmail
      </NavLink>
    </nav>
  );
}
