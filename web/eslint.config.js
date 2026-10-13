import js from '@eslint/js';
import globals from 'globals';
import reactHooks from 'eslint-plugin-react-hooks';
import reactRefresh from 'eslint-plugin-react-refresh';
import tseslint from 'typescript-eslint';

export default tseslint.config(
  { ignores: ['dist', 'node_modules'] },
  {
    extends: [js.configs.recommended, ...tseslint.configs.recommended],
    files: ['**/*.{ts,tsx}'],
    languageOptions: {
      ecmaVersion: 2022,
      globals: globals.browser,
    },
    plugins: {
      'react-hooks': reactHooks,
      'react-refresh': reactRefresh,
    },
    rules: {
      ...reactHooks.configs.recommended.rules,
      'react-refresh/only-export-components': ['warn', { allowConstantExport: true }],
      // Never log tokens or PII: no console output from the app at all.
      'no-console': 'error',
      // Money stays a decimal string. Floats are never used on amounts.
      'no-restricted-globals': [
        'error',
        { name: 'parseFloat', message: 'Amounts are decimal strings; never convert money to floats.' },
        { name: 'localStorage', message: 'Never store tokens or user data in localStorage.' },
        { name: 'sessionStorage', message: 'Never store tokens or user data in sessionStorage.' },
      ],
      'no-restricted-properties': [
        'error',
        { object: 'Number', property: 'parseFloat', message: 'Amounts are decimal strings; never convert money to floats.' },
        { object: 'window', property: 'localStorage', message: 'Never store tokens in localStorage.' },
        { object: 'window', property: 'sessionStorage', message: 'Never store tokens in sessionStorage.' },
      ],
      'no-restricted-syntax': [
        'error',
        {
          selector: "JSXAttribute[name.name='dangerouslySetInnerHTML']",
          message: 'Render API text as text only.',
        },
        {
          selector: "CallExpression[callee.name='Number']",
          message: 'Do not convert values with Number(); amounts stay strings. Use Number.parseInt for integer counts.',
        },
      ],
    },
  },
);
