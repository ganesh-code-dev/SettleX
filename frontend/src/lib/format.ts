import type { ExpenseCategory, ExpenseStatus, SettlementStatus, SplitType } from '../api/types';

/**
 * Formats integer minor units as currency for display only.
 * Financial calculations in SettleX always happen on the backend with integer minor units.
 */
export function formatMoney(minor: number, currency: string): string {
  const major = minor / 100;
  try {
    return new Intl.NumberFormat('en-IN', {
      style: 'currency',
      currency,
      minimumFractionDigits: 2,
      maximumFractionDigits: 2,
    }).format(major);
  } catch {
    return `${currency} ${major.toFixed(2)}`;
  }
}

/** Signed money that reads well in tables: +₹1,250.00 / -₹1,250.00. */
export function formatSignedMoney(minor: number, currency: string): string {
  const formatted = formatMoney(Math.abs(minor), currency);
  if (minor > 0) return `+${formatted}`;
  if (minor < 0) return `-${formatted}`;
  return formatted;
}

/**
 * Parses a decimal amount typed by a user into integer minor units without floating point
 * arithmetic: "12.5" with 2 decimals -> 1250. Returns null for invalid input.
 */
export function parseDecimalToMinor(input: string, decimals = 2): number | null {
  const trimmed = input.trim();
  if (!/^\d+(\.\d+)?$/.test(trimmed)) {
    return null;
  }
  const [wholePart, fractionPart = ''] = trimmed.split('.');
  if (fractionPart.length > decimals) {
    return null;
  }
  const fraction = fractionPart.padEnd(decimals, '0');
  const factor = 10 ** decimals;
  const whole = Number(wholePart);
  if (!Number.isSafeInteger(whole) || whole > Math.floor(Number.MAX_SAFE_INTEGER / factor)) {
    return null;
  }
  return whole * factor + Number(fraction || '0');
}

/** Converts minor units back to an editable text value: 1250 -> "12.50". */
export function minorToInput(minor: number, decimals = 2): string {
  const factor = 10 ** decimals;
  const whole = Math.floor(minor / factor);
  const fraction = String(minor % factor).padStart(decimals, '0');
  return `${whole}.${fraction}`;
}

/** Formats basis points (10000 = 100%) as a percentage string. */
export function formatPercentBps(bps: number): string {
  const percent = bps / 100;
  return `${Number.isInteger(percent) ? percent : percent.toFixed(2)}%`;
}

export function formatDate(iso: string): string {
  const date = new Date(iso.length <= 10 ? `${iso}T00:00:00` : iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
}

export function formatDateTime(iso: string | null): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString('en-IN', {
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
  });
}

/** "2026-12" -> "Dec 2026" */
export function formatMonth(month: string): string {
  const [year, monthIndex] = month.split('-').map(Number);
  if (!year || !monthIndex) return month;
  return new Date(year, monthIndex - 1, 1).toLocaleDateString('en-IN', { month: 'short', year: 'numeric' });
}

/** Today's local date as yyyy-mm-dd (used for date inputs and "not in the future" checks). */
export function todayIso(): string {
  const now = new Date();
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `${year}-${month}-${day}`;
}

export const CATEGORY_LABELS: Record<ExpenseCategory, string> = {
  FOOD: 'Food',
  TRANSPORT: 'Transport',
  ACCOMMODATION: 'Accommodation',
  UTILITIES: 'Utilities',
  ENTERTAINMENT: 'Entertainment',
  SHOPPING: 'Shopping',
  HEALTH: 'Health',
  TRAVEL: 'Travel',
  OTHER: 'Other',
};

export const CATEGORY_COLORS: Record<ExpenseCategory, string> = {
  FOOD: '#f97316',
  TRANSPORT: '#0ea5e9',
  ACCOMMODATION: '#8b5cf6',
  UTILITIES: '#14b8a6',
  ENTERTAINMENT: '#ec4899',
  SHOPPING: '#eab308',
  HEALTH: '#ef4444',
  TRAVEL: '#6366f1',
  OTHER: '#64748b',
};

export const CATEGORIES = Object.keys(CATEGORY_LABELS) as ExpenseCategory[];

export const SPLIT_TYPE_LABELS: Record<SplitType, string> = {
  EQUAL: 'Equal split',
  EXACT: 'Exact amounts',
  PERCENTAGE: 'Percentage',
  SHARES: 'Custom shares',
};

export const SPLIT_TYPE_HINTS: Record<SplitType, string> = {
  EQUAL: 'Everyone selected pays the same amount. Leftover paise go to the lowest user ids.',
  EXACT: 'Enter the exact amount each selected member owes. The shares must add up to the total.',
  PERCENTAGE: 'Enter a percentage per member (up to 2 decimals). They must add up to 100%.',
  SHARES: 'Enter whole-number units per member. Shares are proportional to the units.',
};

export const PAYMENT_METHOD_LABELS: Record<string, string> = {
  CASH: 'Cash',
  UPI: 'UPI',
  BANK_TRANSFER: 'Bank transfer',
  CARD: 'Card',
  OTHER: 'Other',
};

export const CATEGORY_OPTIONS = CATEGORIES.map((value) => ({ value, label: CATEGORY_LABELS[value] }));

export const CURRENCIES = ['INR', 'USD', 'EUR', 'GBP', 'AED', 'SGD', 'AUD', 'CAD'];

export function expenseStatusLabel(status: ExpenseStatus): string {
  return status === 'ACTIVE' ? 'Active' : 'Reversed';
}

export function settlementStatusLabel(status: SettlementStatus): string {
  switch (status) {
    case 'PENDING':
      return 'Pending';
    case 'CONFIRMED':
      return 'Confirmed';
    case 'CANCELLED':
      return 'Cancelled';
    default:
      return status;
  }
}

export function initials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return '?';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

export function errorMessage(error: unknown): string {
  if (error instanceof Error && error.message) return error.message;
  return 'Something went wrong. Please try again.';
}
