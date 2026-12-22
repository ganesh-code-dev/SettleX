import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthProvider } from '../context/AuthContext';
import { ThemeProvider } from '../context/ThemeContext';
import { TOKEN_STORAGE_KEY } from '../api/client';
import type { DashboardResponse, UserResponse } from '../api/types';
import DashboardPage from './DashboardPage';

function fakeResponse(status: number, body?: unknown) {
  return {
    ok: status >= 200 && status < 300,
    status,
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
  };
}

const USER: UserResponse = {
  id: 1,
  name: 'Asha Rao',
  email: 'asha@example.com',
  role: 'GROUP_ADMIN',
  currency: 'INR',
  createdAt: '2026-12-01T10:00:00',
};

const DASHBOARD: DashboardResponse = {
  defaultCurrency: 'INR',
  overview: {
    currency: 'INR',
    groupCount: 1,
    totalExpenseMinor: 162500,
    youOweMinor: 37500,
    youAreOwedMinor: 162500,
    netBalanceMinor: 12500,
  },
  otherCurrencies: [],
  groups: [
    {
      id: 7,
      name: 'Goa Trip',
      currency: 'INR',
      memberCount: 4,
      totalExpenseMinor: 162500,
      myNetBalanceMinor: 12500,
      pendingSettlementId: 3,
      lastActivityAt: '2026-12-20T18:30:00',
    },
  ],
  recentExpenses: [
    {
      id: 11,
      groupId: 7,
      groupName: 'Goa Trip',
      description: 'Beach shack dinner',
      amountMinor: 55000,
      currency: 'INR',
      category: 'FOOD',
      expenseDate: '2026-12-20',
      paidByNames: ['Bala'],
      myShareMinor: 13750,
      paidByMe: false,
    },
  ],
  categoryBreakdown: [{ category: 'FOOD', amountMinor: 100000, expenseCount: 2, shareBps: 6154 }],
  monthlySpending: [{ month: '2026-12', amountMinor: 162500 }],
  pendingSettlements: [],
};

function stubApi() {
  const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input);
    if (url.endsWith('/api/users/me')) return fakeResponse(200, USER);
    if (url.endsWith('/api/dashboard')) return fakeResponse(200, DASHBOARD);
    return fakeResponse(404, { code: 'NOT_FOUND', message: 'Not found' });
  });
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

function renderDashboard() {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <ThemeProvider>
        <AuthProvider>
          <Routes>
            <Route path="/" element={<DashboardPage />} />
          </Routes>
        </AuthProvider>
      </ThemeProvider>
    </MemoryRouter>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  localStorage.clear();
});

describe('DashboardPage', () => {
  it('shows the greeting, totals and groups from the real API contract', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'jwt-test');
    stubApi();
    renderDashboard();

    expect(await screen.findByText('Hello, Asha')).toBeInTheDocument();
    expect(screen.getByText('Total expenses (INR)')).toBeInTheDocument();
    expect(screen.getAllByText(/1,625\.00/).length).toBeGreaterThan(0);
    expect(screen.getByText('Goa Trip')).toBeInTheDocument();
    expect(screen.getByText('To confirm')).toBeInTheDocument();
    expect(screen.getByText('Beach shack dinner')).toBeInTheDocument();
    expect(screen.getByText('Your share:')).toBeInTheDocument();
    const groupLink = screen.getByRole('link', { name: /Goa Trip/ });
    expect(groupLink).toHaveAttribute('href', '/groups/7');
  });

  it('shows an error banner with retry when the dashboard request fails', async () => {
    localStorage.setItem(TOKEN_STORAGE_KEY, 'jwt-test');
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith('/api/users/me')) return fakeResponse(200, USER);
      return fakeResponse(500, { code: 'INTERNAL_ERROR', message: 'Dashboard is unavailable right now' });
    });
    vi.stubGlobal('fetch', fetchMock);
    renderDashboard();

    expect(await screen.findByText('Dashboard is unavailable right now')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /retry/i })).toBeInTheDocument();
  });
});
