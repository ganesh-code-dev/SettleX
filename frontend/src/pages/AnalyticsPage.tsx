import { useCallback, useEffect, useState } from 'react';
import {
  BarChart3,
  CalendarRange,
  PieChart as PieChartIcon,
  Receipt,
  Scale,
  TrendingUp,
  Users,
} from 'lucide-react';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Cell,
  Legend,
  Pie,
  PieChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { analyticsApi } from '../api/endpoints';
import type { GroupAnalyticsResponse } from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import {
  CATEGORY_COLORS,
  CATEGORY_LABELS,
  errorMessage,
  formatDate,
  formatMoney,
  formatMonth,
  formatPercentBps,
} from '../lib/format';
import {
  Badge,
  Card,
  CardHeader,
  EmptyState,
  ErrorBanner,
  NetBalance,
  PageLoader,
  StatCard,
} from '../components/ui';
import { formatCompactMoney, useChartTheme } from '../components/charts';

export default function AnalyticsPage() {
  const { group } = useGroupContext();
  const [analytics, setAnalytics] = useState<GroupAnalyticsResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const chart = useChartTheme();

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setAnalytics(await analyticsApi.group(group.id));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [group.id]);

  useEffect(() => {
    void load();
  }, [load, group.updatedAt]);

  if (loading && !analytics) {
    return <PageLoader label="Building analytics…" />;
  }
  if (error && !analytics) {
    return <ErrorBanner message={error} onRetry={() => void load()} />;
  }
  if (!analytics) return null;

  const currency = analytics.currency;
  const memberChartData = analytics.memberSpending.map((member) => ({
    name: member.name,
    paid: member.paidMinor,
    share: member.shareMinor,
  }));

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} onRetry={() => void load()} />}

      <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
        <StatCard
          label={`Total expenses (${currency})`}
          value={formatMoney(analytics.totalExpenseMinor, currency)}
          hint={`${analytics.activeExpenseCount} active ${analytics.activeExpenseCount === 1 ? 'expense' : 'expenses'}`}
          icon={<Receipt className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Average expense"
          value={formatMoney(analytics.averageExpenseMinor, currency)}
          hint="Total divided by active expense count"
          icon={<BarChart3 className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Largest expense"
          value={formatMoney(analytics.largestExpenseMinor, currency)}
          hint="Biggest single active expense"
          icon={<TrendingUp className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Members"
          value={analytics.memberCount}
          hint="People sharing this ledger"
          icon={<Users className="h-5 w-5" aria-hidden="true" />}
        />
      </div>

      {analytics.activeExpenseCount === 0 ? (
        <Card className="p-6">
          <EmptyState
            title="No active expenses to analyse"
            description="Add an expense (or reverse a mistake) and the charts will update from real ledger data."
          />
        </Card>
      ) : (
        <>
          <div className="grid gap-4 xl:grid-cols-3">
            <Card className="xl:col-span-2">
              <CardHeader
                title="Monthly spending trend"
                subtitle={`Total group expenses per month in ${currency} (up to 12 months)`}
                icon={<CalendarRange className="h-4 w-4" aria-hidden="true" />}
              />
              <div className="h-72 w-full p-4 sm:p-5">
                <ResponsiveContainer width="100%" height="100%">
                  <AreaChart data={analytics.monthlySpending} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
                    <defs>
                      <linearGradient id="analyticsTrend" x1="0" y1="0" x2="0" y2="1">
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
                      tickFormatter={(value: number) => formatCompactMoney(value, currency)}
                      tick={{ fontSize: 12, fill: chart.axis }}
                      axisLine={false}
                      tickLine={false}
                      width={70}
                    />
                    <Tooltip
                      formatter={(value) => [formatMoney(Number(value), currency), 'Spent']}
                      labelFormatter={(label) => formatMonth(String(label))}
                      contentStyle={chart.tooltip}
                    />
                    <Area type="monotone" dataKey="amountMinor" stroke="#6366f1" strokeWidth={2.5} fill="url(#analyticsTrend)" />
                  </AreaChart>
                </ResponsiveContainer>
              </div>
            </Card>

            <Card>
              <CardHeader
                title="Category breakdown"
                subtitle="Share of total spending"
                icon={<PieChartIcon className="h-4 w-4" aria-hidden="true" />}
              />
              <div className="p-4 sm:p-5">
                <div className="h-40 w-full">
                  <ResponsiveContainer width="100%" height="100%">
                    <PieChart>
                      <Pie
                        data={analytics.categoryBreakdown}
                        dataKey="amountMinor"
                        nameKey="category"
                        innerRadius={44}
                        outerRadius={72}
                        paddingAngle={2}
                        strokeWidth={0}
                      >
                        {analytics.categoryBreakdown.map((item) => (
                          <Cell key={item.category} fill={CATEGORY_COLORS[item.category]} />
                        ))}
                      </Pie>
                      <Tooltip
                        formatter={(value, name) => [
                          formatMoney(Number(value), currency),
                          CATEGORY_LABELS[name as keyof typeof CATEGORY_LABELS] ?? String(name),
                        ]}
                        contentStyle={chart.tooltip}
                      />
                    </PieChart>
                  </ResponsiveContainer>
                </div>
                <ul className="mt-3 space-y-2">
                  {analytics.categoryBreakdown.map((item) => (
                    <li key={item.category} className="flex items-center justify-between gap-3 text-sm">
                      <span className="flex min-w-0 items-center gap-2">
                        <span className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: CATEGORY_COLORS[item.category] }} />
                        <span className="truncate text-slate-600 dark:text-slate-300">{CATEGORY_LABELS[item.category]}</span>
                      </span>
                      <span className="shrink-0 text-right">
                        <span className="font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                          {formatMoney(item.amountMinor, currency)}
                        </span>
                        <span className="ml-1.5 text-xs text-slate-500">{formatPercentBps(item.shareBps)}</span>
                      </span>
                    </li>
                  ))}
                </ul>
              </div>
            </Card>
          </div>

          <Card>
            <CardHeader
              title="Paid vs share by member"
              subtitle="How much each member paid compared with how much of the expenses they owe"
              icon={<Scale className="h-4 w-4" aria-hidden="true" />}
            />
            <div className="h-72 w-full p-4 sm:p-5">
              <ResponsiveContainer width="100%" height="100%">
                <BarChart data={memberChartData} margin={{ top: 8, right: 8, left: 0, bottom: 0 }} barGap={4}>
                  <CartesianGrid strokeDasharray="3 3" vertical={false} stroke={chart.grid} />
                  <XAxis dataKey="name" tick={{ fontSize: 12, fill: chart.axis }} axisLine={false} tickLine={false} interval={0} />
                  <YAxis
                    tickFormatter={(value: number) => formatCompactMoney(value, currency)}
                    tick={{ fontSize: 12, fill: chart.axis }}
                    axisLine={false}
                    tickLine={false}
                    width={70}
                  />
                  <Tooltip
                    formatter={(value, name) => [
                      formatMoney(Number(value), currency),
                      name === 'paid' ? 'Paid' : 'Share',
                    ]}
                    contentStyle={chart.tooltip}
                    cursor={{ fill: chart.dark ? 'rgba(148,163,184,0.08)' : 'rgba(15,23,42,0.04)' }}
                  />
                  <Legend formatter={(value) => (value === 'paid' ? 'Paid' : 'Share')} wrapperStyle={{ fontSize: 12 }} />
                  <Bar dataKey="paid" fill="#6366f1" radius={[6, 6, 0, 0]} maxBarSize={36} />
                  <Bar dataKey="share" fill="#f59e0b" radius={[6, 6, 0, 0]} maxBarSize={36} />
                </BarChart>
              </ResponsiveContainer>
            </div>
            <div className="overflow-x-auto border-t border-slate-100 dark:border-slate-800">
              <table className="w-full min-w-[560px] text-left text-sm">
                <thead>
                  <tr className="border-b border-slate-100 text-xs uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                    <th className="px-5 py-3 font-medium">Member</th>
                    <th className="px-5 py-3 text-right font-medium">Paid</th>
                    <th className="px-5 py-3 text-right font-medium">Share</th>
                    <th className="px-5 py-3 text-right font-medium">Net</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                  {analytics.memberSpending.map((member) => (
                    <tr key={member.userId}>
                      <td className="px-5 py-3 font-medium text-slate-900 dark:text-slate-100">{member.name}</td>
                      <td className="px-5 py-3 text-right tabular-nums text-slate-700 dark:text-slate-300">
                        {formatMoney(member.paidMinor, currency)}
                      </td>
                      <td className="px-5 py-3 text-right tabular-nums text-slate-700 dark:text-slate-300">
                        {formatMoney(member.shareMinor, currency)}
                      </td>
                      <td className="px-5 py-3 text-right font-semibold">
                        <NetBalance minor={member.netBalanceMinor} currency={currency} />
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </Card>
        </>
      )}

      <Card>
        <CardHeader
          title="Settlement history"
          subtitle="Every plan ever generated for this group"
          icon={<BarChart3 className="h-4 w-4" aria-hidden="true" />}
        />
        {analytics.settlements.length === 0 ? (
          <div className="p-5">
            <EmptyState title="No settlement plans yet" description="Generate a plan from the Settle up tab to see it here." />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[640px] text-left text-sm">
              <thead>
                <tr className="border-b border-slate-100 text-xs uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                  <th className="px-5 py-3 font-medium">Plan</th>
                  <th className="px-5 py-3 font-medium">Status</th>
                  <th className="px-5 py-3 font-medium">Algorithm</th>
                  <th className="px-5 py-3 text-right font-medium">Transfers</th>
                  <th className="px-5 py-3 text-right font-medium">Total</th>
                  <th className="px-5 py-3 font-medium">Created</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {analytics.settlements.map((settlement) => (
                  <tr key={settlement.id}>
                    <td className="px-5 py-3 font-medium text-slate-900 dark:text-slate-100">#{settlement.id}</td>
                    <td className="px-5 py-3">
                      <Badge
                        tone={
                          settlement.status === 'PENDING'
                            ? 'warning'
                            : settlement.status === 'CONFIRMED'
                              ? 'success'
                              : 'neutral'
                        }
                      >
                        {settlement.status === 'PENDING' ? 'Pending' : settlement.status === 'CONFIRMED' ? 'Confirmed' : 'Cancelled'}
                      </Badge>
                    </td>
                    <td className="px-5 py-3 text-slate-600 dark:text-slate-300">
                      {settlement.algorithm === 'EXACT' ? 'Exact minimum' : 'Greedy'}
                    </td>
                    <td className="px-5 py-3 text-right tabular-nums text-slate-700 dark:text-slate-300">
                      {settlement.transferCount}
                    </td>
                    <td className="px-5 py-3 text-right font-semibold tabular-nums text-slate-900 dark:text-slate-100">
                      {formatMoney(settlement.totalAmountMinor, currency)}
                    </td>
                    <td className="px-5 py-3 text-slate-600 dark:text-slate-300">{formatDate(settlement.createdAt)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}
