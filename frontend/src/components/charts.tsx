import type { CSSProperties } from 'react';
import { useTheme } from '../context/ThemeContext';

export interface ChartTheme {
  grid: string;
  axis: string;
  tooltip: CSSProperties;
  dark: boolean;
}

/** Shared colours for Recharts so charts follow the light/dark theme. */
export function useChartTheme(): ChartTheme {
  const { theme } = useTheme();
  const dark = theme === 'dark';
  return {
    dark,
    grid: dark ? '#1e293b' : '#e2e8f0',
    axis: dark ? '#94a3b8' : '#64748b',
    tooltip: {
      backgroundColor: dark ? '#0f172a' : '#ffffff',
      border: `1px solid ${dark ? '#334155' : '#e2e8f0'}`,
      borderRadius: 12,
      color: dark ? '#f1f5f9' : '#0f172a',
      fontSize: 12,
      boxShadow: '0 12px 30px -12px rgba(15, 23, 42, 0.35)',
    },
  };
}

/** Compact axis label: 125000 paise -> "₹1,250". */
export function formatCompactMoney(minor: number, currency: string): string {
  try {
    return new Intl.NumberFormat('en-IN', {
      style: 'currency',
      currency,
      notation: 'compact',
      maximumFractionDigits: 1,
    }).format(minor / 100);
  } catch {
    return `${currency} ${Math.round(minor / 100)}`;
  }
}
