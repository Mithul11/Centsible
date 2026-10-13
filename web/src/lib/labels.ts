import type { AccountType, DuplicateStatus, InjectionFlag, TransactionKind } from '../api/types';

const ACCOUNT_TYPES: Record<string, string> = {
  BANK: 'Bank account',
  CARD: 'Credit card',
  CASH: 'Cash',
  WALLET: 'Wallet',
  EXTERNAL: 'External',
};

export function accountTypeLabel(type: AccountType): string {
  return ACCOUNT_TYPES[type] ?? type;
}

const KINDS: Record<TransactionKind, string> = {
  EXPENSE: 'Expense',
  INCOME: 'Income',
  TRANSFER: 'Transfer',
  OPENING_BALANCE: 'Opening balance',
};

export function kindLabel(kind: TransactionKind): string {
  return KINDS[kind] ?? kind;
}

export const DUPLICATE_LABELS: Record<DuplicateStatus, string> = {
  NONE: 'New',
  DUPLICATE: 'Duplicate (already recorded, will be skipped)',
  DUPLICATE_IN_BATCH: 'Duplicate of an earlier row (will be skipped)',
  POSSIBLE_DUPLICATE: 'Possible duplicate (same date and amount already recorded)',
};

export const DUPLICATE_SHORT: Record<DuplicateStatus, string> = {
  NONE: 'New',
  DUPLICATE: 'Duplicate',
  DUPLICATE_IN_BATCH: 'Duplicate in file',
  POSSIBLE_DUPLICATE: 'Possible duplicate',
};

export const FLAG_LABELS: Record<InjectionFlag, string> = {
  INSTRUCTION_OVERRIDE: 'Tries to override instructions',
  ROLE_REASSIGNMENT: 'Tries to reassign an AI role',
  ROLE_MARKER: 'Contains chat role markers',
  EMBEDDED_URL: 'Contains a web address',
  ACTION_REQUEST: 'Asks an AI to take an action',
};
