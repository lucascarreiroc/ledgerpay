export type Currency = 'BRL' | 'USD' | 'EUR';
export const CURRENCIES: readonly Currency[] = ['BRL', 'USD', 'EUR'];

export interface Account {
  id: string;
  currency: Currency;
  balance: number;
  createdAt: string;
}

export interface Transfer {
  id: string;
  kind: 'DEPOSIT' | 'TRANSFER';
  sourceAccountId: string;
  destinationAccountId: string;
  amount: number;
  currency: Currency;
  description: string | null;
  createdAt: string;
}

export interface TransferRequest {
  sourceAccountId: string;
  destinationAccountId: string;
  amount: number;
  currency: Currency;
  description?: string;
}

export interface LedgerEntry {
  id: string;
  transferId: string;
  direction: 'DEBIT' | 'CREDIT';
  amount: number;
  balanceAfter: number;
  currency: Currency;
  createdAt: string;
}

export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export type NotificationType = 'DEPOSIT_CONFIRMED' | 'TRANSFER_SENT' | 'TRANSFER_RECEIVED';

export interface AppNotification {
  id: string;
  type: NotificationType;
  transferId: string;
  accountId: string;
  counterpartyAccount: string | null;
  amount: number;
  currency: Currency;
  createdAt: string;
  read: boolean;
}

export interface NotificationsFeed {
  unread: number;
  items: AppNotification[];
}

/** RFC 9457 problem returned by the API on every error. */
export interface Problem {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  errors?: Record<string, string>;
  /** Sent with 429 rate-limit-exceeded. */
  retryAfterSeconds?: number;
}
