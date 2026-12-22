import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  ArrowDownRight,
  ArrowUpRight,
  HandCoins,
  Layers,
  PieChart as PieChartIcon,
  Plus,
  Receipt,
  TrendingUp,
  Users,
} from 'lucide-react';
import {
  Area,
  AreaChart,
  CartesianGrid,
  Cell,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { analyticsApi } from '../api/endpoints';
import type { DashboardResponse } from '../api/types';
import { useAuth } from '../context/AuthContext';
import {
  CATEGORY_COLORS,
  CATEGORY_LABELS,
  errorMessage,
  formatDate,
  formatMoney,
  formatMonth,
  formatPercentBps,
} from '../lib/format';
import { Badge, Button, Card, CardHeader, EmptyState, ErrorBanner, NetBalance, PageHeader, PageLoader, StatCard } from '../components/ui';
import { formatCompactMoney, useChartTheme } from '../components/charts';

export default function DashboardPage() {
  const { user } = useAuth();
  const [data, setData] = useState<DashboardResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const chart = useChartTheme();

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setData(await analyticsApi.dashboard());
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  if (loading && !data) {
    return <PageLoader label="Loading your dashboard…" />;
  }
  if (error && !data) {
    return <ErrorBanner message={error} onRetry={() => void load()} />;
  }
  if (!data) return null;

  const { overview, defaultCurrency } = data;
  const firstName = user?.name.split(' ')[0] ?? 'there';
  const netTone = overview.netBalanceMinor > 0 ? 'positive' : overview.netBalanceMinor < 0 ? 'negative' : 'default';

  return (
    <div className="space-y-6">
      <PageHeader
        title={`Hello, ${firstName}`}
        description="Here is where your money stands across every group you belong to."
        actions={
          <>
            <Link to="/groups">
              <Button variant="secondary">
                <Users className="h-4 w-4" aria-hidden="true" />
                View groups
              </Button>
            </Link>
            <Link to="/groups">
              <Button>
                <Plus className="h-4 w-4" aria-hidden="true" />
                New group
              </Button>
            </Link>
          </>
        }
      />

      {error && <ErrorBanner message={error} onRetry={() => void load()} />}

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard
          label={`Total expenses (${defaultCurrency})`}
          value={formatMoney(overview.totalExpenseMinor, defaultCurrency)}
          hint={`${overview.groupCount} ${overview.groupCount === 1 ? 'group' : 'groups'} in ${defaultCurrency}`}
          icon={<Receipt className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="You owe"
          value={formatMoney(overview.youOweMinor, defaultCurrency)}
          hint="Outstanding amount you need to pay"
          tone={overview.youOweMinor > 0 ? 'negative' : 'default'}
          icon={<ArrowUpRight className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Owed to you"
          value={formatMoney(overview.youAreOwedMinor, defaultCurrency)}
          hint="Outstanding amount you should receive"
          tone={overview.youAreOwedMinor > 0 ? 'positive' : 'default'}
          icon={<ArrowDownRight className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Net balance"
          value={<NetBalance minor={overview.netBalanceMinor} currency={defaultCurrency} />}
          hint={overview.netBalanceMinor > 0 ? 'You are owed overall' : overview.netBalanceMinor < 0 ? 'You owe overall' : 'Everything is settled'}
          tone={netTone}
          icon={<TrendingUp className="h-5 w-5" aria-hidden="true" />}
        />
      </div>

      {data.otherCurrencies.length > 0 && (
        <Card className="p-5">
          <div className="flex items-center gap-2 text-sm font-semibold text-slate-900 dark:text-slate-100">
            <Layers className="h-4 w-4 text-brand-500" aria-hidden="true" />
            Other currencies
          </div>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            Amounts in different currencies are never added together.
          </p>
          <div className="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {data.otherCurrencies.map((entry) => (
              <div key={entry.currency} className="rounded-xl border border-slate-200 p-4 dark:border-slate-800">
                <div className="flex items-center justify-between">
                  <Badge tone="brand">{entry.currency}</Badge>
                  <span className="text-xs text-slate-500">{entry.groupCount} groups</span>
                </div>
                <p className="mt-3 text-lg font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                  {formatMoney(entry.totalExpenseMinor, entry.currency)}
                </p>
                <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                  Net: <NetBalance minor={entry.netBalanceMinor} currency={entry.currency} />
                </p>
              </div>
            ))}
          </div>
        </Card>
      )}

      <div className="grid gap-4 xl:grid-cols-3">
        <Card className="xl:col-span-2">
          <CardHeader
            title="Monthly spending"
            subtitle={`Total group expenses in ${defaultCurrency}, last 6 months`}
            icon={<TrendingUp className="h-4 w-4" aria-hidden="true" />}
          />
          <div className="p-4 sm:p-5">
            {data.monthlySpending.length === 0 ? (
              <EmptyState title="No spending yet" description="Add your first expense to see the monthly trend." />
            ) : (
              <div className="h-64 w-full">
                <ResponsiveContainer width="100%" height="100%">
                  <AreaChart data={data.monthlySpending} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                    <defs>
                      <linearGradient id="dashboardSpend" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stopColor="#6366f1" stopOpacity={0.35} />
                        <stop offset="100%" stopColor="#6366f1" stopOpacity={0.02} />
                      </linearGradient>
                    </defs>
                    <CartesianGrid strokeDasharray="3 3" vertical={false} stroke={chart.grid} />
                    <XAxis
                      dataKey="month"
                      tickFormatter={formatMonth}
                      tick={{ fontSize: 12, fill: chart.axis }}
                      axisLine={false}
                      tickLine={false}
                    />
                    <YAxis
                      tickFormatter={(value: number) => formatCompactMoney(value, defaultCurrency)}
                      tick={{ fontSize: 12, fill: chart.axis }}
                      axisLine={false}
                      tickLine={false}
                      width={70}
                    />
                    <Tooltip
                      formatter={(value) => [formatMoney(Number(value), defaultCurrency), 'Spent']}
                      labelFormatter={(label) => formatMonth(String(label))}
                      contentStyle={chart.tooltip}
                    />
                    <Area
                      type="monotone"
                      dataKey="amountMinor"
                      stroke="#6366f1"
                      strokeWidth={2.5}
                      fill="url(#dashboardSpend)"
                    />
                  </AreaChart>
                </ResponsiveContainer>
              </div>
            )}
          </div>
        </Card>

        <Card>
          <CardHeader
            title="Your spending by category"
            subtitle={`Your share of expenses in ${defaultCurrency}`}
            icon={<PieChartIcon className="h-4 w-4" aria-hidden="true" />}
          />
          <div className="p-4 sm:p-5">
            {data.categoryBreakdown.length === 0 ? (
              <EmptyState title="Nothing to show yet" description="Categories appear once you share an expense." />
            ) : (
              <>
                <div className="h-44 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <PieChart>
                      <Pie
                        data={data.categoryBreakdown}
                        dataKey="amountMinor"
                        nameKey="category"
                        innerRadius={48}
                        outerRadius={78}
                        paddingAngle={2}
                        strokeWidth={0}
                      >
                        {data.categoryBreakdown.map((item) => (
                          <Cell key={item.category} fill={CATEGORY_COLORS[item.category]} />
                        ))}
                      </Pie>
                      <Tooltip
                        formatter={(value, name) => [
                          formatMoney(Number(value), defaultCurrency),
                          CATEGORY_LABELS[name as keyof typeof CATEGORY_LABELS] ?? String(name),
                        ]}
                        contentStyle={chart.tooltip}
                      />
                    </PieChart>
                  </ResponsiveContainer>
                </div>
                <ul className="mt-3 space-y-2">
                  {data.categoryBreakdown.slice(0, 6).map((item) => (
                    <li key={item.category} className="flex items-center justify-between gap-3 text-sm">
                      <span className="flex min-w-0 items-center gap-2">
                        <span
                          className="h-2.5 w-2.5 shrink-0 rounded-full"
                          style={{ backgroundColor: CATEGORY_COLORS[item.category] }}
                        />
                        <span className="truncate text-slate-600 dark:text-slate-300">{CATEGORY_LABELS[item.category]}</span>
                      </span>
                      <span className="shrink-0 text-right">
                        <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                          {formatMoney(item.amountMinor, defaultCurrency)}
                        </span>
                        <span className="ml-1.5 text-xs text-slate-500">{formatPercentBps(item.shareBps)}</span>
                      </span>
                    </li>
                  ))}
                </ul>
              </>
            )}
          </div>
        </Card>
      </div>

      {data.pendingSettlements.length > 0 && (
        <Card>
          <CardHeader
            title="Settlement suggestions waiting for confirmation"
            subtitle="These are suggestions only until a member confirms them"
            icon={<HandCoins className="h-4 w-4" aria-hidden="true" />}
          />
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {data.pendingSettlements.map((item) => (
              <li key={item.id} className="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
                <div>
                  <p className="text-sm font-semibold text-slate-900 dark:text-slate-100">{item.groupName}</p>
                  <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                    {item.transferCount} {item.transferCount === 1 ? 'transfer' : 'transfers'} ·{' '}
                    {formatMoney(item.totalAmountMinor, item.currency)} total · created {formatDate(item.createdAt)}
                  </p>
                </div>
                <div className="flex items-center gap-2">
                  <Badge tone="warning">Pending</Badge>
                  <Link to={`/groups/${item.groupId}/settlements`}>
                    <Button variant="secondary" size="sm">
                      Review plan
                    </Button>
                  </Link>
                </div>
              </li>
            ))}
          </ul>
        </Card>
      )}

      <div className="grid gap-4 xl:grid-cols-3">
        <div className="space-y-4 xl:col-span-2">
          <Card>
            <CardHeader
              title="Your groups"
              subtitle="Live balance in each group"
              icon={<Users className="h-4 w-4" aria-hidden="true" />}
              action={
                <Link to="/groups">
                  <Button variant="ghost" size="sm">
                    See all
                  </Button>
                </Link>
              }
            />
            {data.groups.length === 0 ? (
              <div className="p-5">
                <EmptyState
                  title="No groups yet"
                  description="Create a group for a trip, your flat or your team and add your first expense."
                  action={
                    <Link to="/groups">
                      <Button>
                        <Plus className="h-4 w-4" aria-hidden="true" />
                        Create a group
                      </Button>
                    </Link>
                  }
                />
              </div>
            ) : (
              <ul className="grid gap-3 p-4 sm:grid-cols-2 sm:p-5">
                {data.groups.map((group) => (
                  <li key={group.id}>
                    <Link
                      to={`/groups/${group.id}`}
                      className="block rounded-xl border border-slate-200 p-4 transition hover:border-brand-300 hover:shadow-card dark:border-slate-800 dark:hover:border-brand-500/50"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div className="min-w-0">
                          <p className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">{group.name}</p>
                          <p className="mt-0.5 text-xs text-slate-500 dark:text-slate-400">
                            {group.memberCount} members · {group.currency}
                          </p>
                        </div>
                        {group.pendingSettlementId !== null && <Badge tone="warning">To confirm</Badge>}
                      </div>
                      <div className="mt-4 flex items-end justify-between gap-2">
                        <div>
                          <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Total spend</p>
                          <p className="text-sm font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                            {formatMoney(group.totalExpenseMinor, group.currency)}
                          </p>
                        </div>
                        <div className="text-right">
                          <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Your balance</p>
                          <NetBalance minor={group.myNetBalanceMinor} currency={group.currency} className="text-sm" />
                        </div>
                      </div>
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </Card>
        </div>

        <Card>
          <CardHeader title="Recent transactions" subtitle="Latest shared expenses" icon={<Receipt className="h-4 w-4" aria-hidden="true" />} />
          {data.recentExpenses.length === 0 ? (
            <div className="p-5">
              <EmptyState title="No expenses yet" description="Your latest expenses will appear here." />
            </div>
          ) : (
            <ul className="divide-y divide-slate-100 dark:divide-slate-800">
              {data.recentExpenses.map((expense) => (
                <li key={expense.id} className="flex items-start gap-3 px-5 py-3.5">
                  <span
                    className="mt-1 h-8 w-1.5 shrink-0 rounded-full"
                    style={{ backgroundColor: CATEGORY_COLORS[expense.category] }}
                    aria-hidden="true"
                  />
                  <div className="min-w-0 flex-1">
                    <div className="flex items-start justify-between gap-3">
                      <p className="truncate text-sm font-medium text-slate-900 dark:text-slate-100">{expense.description}</p>
                      <p className="shrink-0 text-sm font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                        {formatMoney(expense.amountMinor, expense.currency)}
                      </p>
                    </div>
                    <p className="mt-0.5 truncate text-xs text-slate-500 dark:text-slate-400">
                      {expense.groupName} · {expense.paidByMe ? 'You paid' : `${expense.paidByNames.join(', ')} paid`} ·{' '}
                      {formatDate(expense.expenseDate)}
                    </p>
                    <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                      Your share: <span className="font-medium text-slate-700 dark:text-slate-300">{formatMoney(expense.myShareMinor, expense.currency)}</span>
                    </p>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </div>
  );
}
