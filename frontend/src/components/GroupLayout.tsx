import { useCallback, useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useOutletContext, useParams } from 'react-router-dom';
import { ArrowLeft, BarChart3, HandCoins, Plus, Users } from 'lucide-react';
import { groupsApi } from '../api/endpoints';
import type { GroupDetailResponse } from '../api/types';
import { errorMessage } from '../lib/format';
import { Badge, Button, ErrorBanner, PageLoader, cx } from './ui';

export interface GroupOutletContext {
  group: GroupDetailResponse;
  reload: () => Promise<void>;
  applyGroup: (group: GroupDetailResponse) => void;
}

export function useGroupContext(): GroupOutletContext {
  return useOutletContext<GroupOutletContext>();
}

const TABS = [
  { to: '', label: 'Overview', end: true },
  { to: 'expenses', label: 'Expenses', end: false },
  { to: 'balances', label: 'Balances', end: false },
  { to: 'settlements', label: 'Settle up', end: false },
  { to: 'analytics', label: 'Analytics', end: false },
  { to: 'members', label: 'Members', end: false },
];

/** Layout for every group page: loads the group once and shares it with child routes. */
export function GroupLayout() {
  const { groupId } = useParams();
  const numericGroupId = Number(groupId);
  const [group, setGroup] = useState<GroupDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    setError(null);
    try {
      const detail = await groupsApi.get(numericGroupId);
      setGroup(detail);
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setLoading(false);
    }
  }, [numericGroupId]);

  useEffect(() => {
    setLoading(true);
    setGroup(null);
    void load();
  }, [load]);

  if (loading && !group) {
    return <PageLoader label="Loading group…" />;
  }
  if (error && !group) {
    return <ErrorBanner message={error} onRetry={() => void load()} />;
  }
  if (!group) {
    return null;
  }

  return (
    <div className="space-y-6">
      <div>
        <Link
          to="/groups"
          className="inline-flex items-center gap-1.5 text-sm font-medium text-slate-500 transition hover:text-brand-600 dark:text-slate-400 dark:hover:text-brand-300"
        >
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
          All groups
        </Link>
        <div className="mt-3 flex flex-wrap items-start justify-between gap-4">
          <div className="min-w-0">
            <div className="flex flex-wrap items-center gap-2">
              <h1 className="truncate text-2xl font-semibold tracking-tight text-slate-900 dark:text-slate-50 sm:text-[28px]">
                {group.name}
              </h1>
              <Badge tone="brand">{group.currency}</Badge>
              {group.myRole === 'ADMIN' && <Badge tone="info">Group admin</Badge>}
            </div>
            {group.description ? (
              <p className="mt-1 max-w-2xl text-sm text-slate-500 dark:text-slate-400">{group.description}</p>
            ) : (
              <p className="mt-1 text-sm text-slate-400">No description</p>
            )}
            <p className="mt-1 flex items-center gap-1.5 text-xs text-slate-500 dark:text-slate-400">
              <Users className="h-3.5 w-3.5" aria-hidden="true" />
              {group.memberCount} {group.memberCount === 1 ? 'member' : 'members'} · created by {group.createdByName}
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <Link to={`/groups/${group.id}/expenses/new`}>
              <Button>
                <Plus className="h-4 w-4" aria-hidden="true" />
                Add expense
              </Button>
            </Link>
            <Link to={`/groups/${group.id}/settlements`}>
              <Button variant="secondary">
                <HandCoins className="h-4 w-4" aria-hidden="true" />
                Settle up
              </Button>
            </Link>
            <Link to={`/groups/${group.id}/analytics`} className="hidden sm:block">
              <Button variant="secondary">
                <BarChart3 className="h-4 w-4" aria-hidden="true" />
                Analytics
              </Button>
            </Link>
          </div>
        </div>
      </div>

      {error && <ErrorBanner message={error} onRetry={() => void load()} />}

      <div className="overflow-x-auto border-b border-slate-200 dark:border-slate-800">
        <nav className="-mb-px flex min-w-max gap-1" aria-label="Group sections">
          {TABS.map((tab) => (
            <NavLink
              key={tab.to}
              to={tab.to === '' ? `/groups/${group.id}` : `/groups/${group.id}/${tab.to}`}
              end={tab.end}
              className={({ isActive }) =>
                cx(
                  'whitespace-nowrap border-b-2 px-3.5 py-2.5 text-sm font-medium transition sm:px-4',
                  isActive
                    ? 'border-brand-600 text-brand-700 dark:border-brand-400 dark:text-brand-300'
                    : 'border-transparent text-slate-500 hover:border-slate-300 hover:text-slate-800 dark:text-slate-400 dark:hover:border-slate-700 dark:hover:text-slate-200',
                )
              }
            >
              {tab.label}
            </NavLink>
          ))}
        </nav>
      </div>

      <Outlet context={{ group, reload: load, applyGroup: setGroup } satisfies GroupOutletContext} />
    </div>
  );
}
