import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { HandCoins, Info, Receipt, Scale, Wallet } from 'lucide-react';
import { balancesApi } from '../api/endpoints';
import type { GroupBalancesResponse } from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import { useAuth } from '../context/AuthContext';
import { errorMessage, formatMoney } from '../lib/format';
import {
  Avatar,
  Badge,
  Button,
  Card,
  CardHeader,
  EmptyState,
  ErrorBanner,
  NetBalance,
  PageLoader,
  StatCard,
  cx,
} from '../components/ui';

export default function BalancesPage() {
  const { group } = useGroupContext();
  const { user } = useAuth();
  const [balances, setBalances] = useState<GroupBalancesResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      setBalances(await balancesApi.get(group.id));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [group.id]);

  useEffect(() => {
    void load();
  }, [load, group.updatedAt]);

  if (loading && !balances) {
    return <PageLoader label="Calculating balances…" />;
  }
  if (error && !balances) {
    return <ErrorBanner message={error} onRetry={() => void load()} />;
  }
  if (!balances) return null;

  const myBalance = balances.balances.find((entry) => entry.userId === user?.id);
  const myNet = myBalance?.netBalanceMinor ?? 0;
  const maxAbs = Math.max(1, ...balances.balances.map((entry) => Math.abs(entry.netBalanceMinor)));
  const currency = balances.currency;

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} onRetry={() => void load()} />}

      <div className="grid gap-4 sm:grid-cols-3">
        <StatCard
          label="Total group expenses"
          value={formatMoney(balances.totalExpenseMinor, currency)}
          hint={`${balances.expenseCount} active ${balances.expenseCount === 1 ? 'expense' : 'expenses'} (reversed expenses excluded)`}
          icon={<Wallet className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Outstanding to settle"
          value={formatMoney(balances.totalOutstandingMinor, currency)}
          hint="Sum of all positive net balances"
          icon={<Scale className="h-5 w-5" aria-hidden="true" />}
        />
        <StatCard
          label="Your net balance"
          value={<NetBalance minor={myNet} currency={currency} />}
          hint={myNet > 0 ? 'You should receive this' : myNet < 0 ? 'You should pay this' : 'You are settled up'}
          tone={myNet > 0 ? 'positive' : myNet < 0 ? 'negative' : 'default'}
          icon={<Receipt className="h-5 w-5" aria-hidden="true" />}
        />
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white px-4 py-3 text-sm dark:border-slate-800 dark:bg-slate-900">
        <span className="flex items-start gap-2 text-slate-600 dark:text-slate-300">
          <Info className="mt-0.5 h-4 w-4 shrink-0 text-brand-500" aria-hidden="true" />
          <span>
            <span className="font-semibold">Net balance = total amount paid − total expense share.</span>{' '}
            Positive means the member should receive money; negative means the member owes money.
          </span>
        </span>
        <Link to={`/groups/${group.id}/settlements`}>
          <Button>
            <HandCoins className="h-4 w-4" aria-hidden="true" />
            Settle up
          </Button>
        </Link>
      </div>

      <Card>
        <CardHeader
          title="Member balances"
          subtitle={`All amounts in ${currency}, stored as whole paise`}
          icon={<Scale className="h-4 w-4" aria-hidden="true" />}
        />
        {balances.balances.length === 0 ? (
          <div className="p-5">
            <EmptyState title="No members yet" description="Add members to the group to see balances." />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[720px] text-left text-sm">
              <thead>
                <tr className="border-b border-slate-100 text-xs uppercase tracking-wide text-slate-500 dark:border-slate-800 dark:text-slate-400">
                  <th className="px-5 py-3 font-medium">Member</th>
                  <th className="px-5 py-3 text-right font-medium">Paid</th>
                  <th className="px-5 py-3 text-right font-medium">Share</th>
                  <th className="px-5 py-3 text-right font-medium">Net balance</th>
                  <th className="px-5 py-3 font-medium">Position</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
                {balances.balances.map((entry) => {
                  const width = Math.max(3, Math.round((Math.abs(entry.netBalanceMinor) / maxAbs) * 100));
                  return (
                    <tr key={entry.userId} className="hover:bg-slate-50/70 dark:hover:bg-slate-800/40">
                      <td className="px-5 py-3.5">
                        <div className="flex items-center gap-3">
                          <Avatar name={entry.name} size="sm" />
                          <div>
                            <p className="font-medium text-slate-900 dark:text-slate-100">
                              {entry.name}
                              {entry.userId === user?.id && <span className="ml-1 text-xs text-slate-400">(you)</span>}
                            </p>
                            <p className="text-xs text-slate-500 dark:text-slate-400">{entry.email}</p>
                          </div>
                        </div>
                      </td>
                      <td className="px-5 py-3.5 text-right tabular-nums text-slate-700 dark:text-slate-300">
                        {formatMoney(entry.paidMinor, currency)}
                      </td>
                      <td className="px-5 py-3.5 text-right tabular-nums text-slate-700 dark:text-slate-300">
                        {formatMoney(entry.shareMinor, currency)}
                      </td>
                      <td className="px-5 py-3.5 text-right font-semibold">
                        <NetBalance minor={entry.netBalanceMinor} currency={currency} />
                      </td>
                      <td className="px-5 py-3.5">
                        <div className="flex items-center gap-3">
                          <div className="h-2 w-28 overflow-hidden rounded-full bg-slate-100 dark:bg-slate-800">
                            <div
                              className={cx(
                                'h-full rounded-full',
                                entry.netBalanceMinor > 0 ? 'bg-emerald-500' : entry.netBalanceMinor < 0 ? 'bg-rose-500' : 'bg-slate-300 dark:bg-slate-700',
                              )}
                              style={{ width: `${entry.netBalanceMinor === 0 ? 3 : width}%` }}
                            />
                          </div>
                          <Badge
                            tone={entry.status === 'IS_OWED' ? 'success' : entry.status === 'OWES' ? 'danger' : 'neutral'}
                          >
                            {entry.status === 'IS_OWED' ? 'Receives' : entry.status === 'OWES' ? 'Owes' : 'Settled'}
                          </Badge>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </Card>
    </div>
  );
}
