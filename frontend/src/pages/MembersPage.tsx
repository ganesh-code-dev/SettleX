import { useState, type FormEvent } from 'react';
import { Crown, Mail, UserPlus, UserRoundX } from 'lucide-react';
import { groupsApi } from '../api/endpoints';
import type { MemberResponse } from '../api/types';
import { useGroupContext } from '../components/GroupLayout';
import { useToast } from '../context/ToastContext';
import { errorMessage, formatDate } from '../lib/format';
import {
  Avatar,
  Badge,
  Button,
  Card,
  CardHeader,
  ErrorBanner,
  Field,
  Input,
  Modal,
  NetBalance,
} from '../components/ui';

export default function MembersPage() {
  const { group, applyGroup, reload } = useGroupContext();
  const toast = useToast();
  const isAdmin = group.myRole === 'ADMIN';

  const [email, setEmail] = useState('');
  const [addError, setAddError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);

  const [removeTarget, setRemoveTarget] = useState<MemberResponse | null>(null);
  const [removeError, setRemoveError] = useState<string | null>(null);
  const [removing, setRemoving] = useState(false);

  const adminCount = group.members.filter((member) => member.memberRole === 'ADMIN').length;
  const balanceFor = (userId: number) => group.balances.balances.find((entry) => entry.userId === userId)?.netBalanceMinor ?? 0;

  const onAddMember = async (event: FormEvent) => {
    event.preventDefault();
    setAddError(null);
    const trimmed = email.trim();
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(trimmed)) {
      setAddError('Enter a valid email address of a registered SettleX user.');
      return;
    }
    setAdding(true);
    try {
      const updated = await groupsApi.addMember(group.id, trimmed);
      applyGroup(updated);
      toast.success(`${trimmed} was added to the group.`);
      setEmail('');
    } catch (err) {
      setAddError(errorMessage(err));
    } finally {
      setAdding(false);
    }
  };

  const openRemove = (member: MemberResponse) => {
    setRemoveError(null);
    setRemoveTarget(member);
  };

  const onConfirmRemove = async () => {
    if (!removeTarget) return;
    setRemoveError(null);
    setRemoving(true);
    try {
      await groupsApi.removeMember(group.id, removeTarget.userId);
      toast.success(`${removeTarget.name} was removed from the group.`);
      setRemoveTarget(null);
      await reload();
    } catch (err) {
      setRemoveError(errorMessage(err));
    } finally {
      setRemoving(false);
    }
  };

  return (
    <div className="grid gap-6 xl:grid-cols-3">
      <div className="space-y-4 xl:col-span-2">
        <Card>
          <CardHeader
            title="Group members"
            subtitle={`${group.memberCount} ${group.memberCount === 1 ? 'member' : 'members'} can record expenses in this group`}
            icon={<Mail className="h-4 w-4" aria-hidden="true" />}
          />
          <ul className="divide-y divide-slate-100 dark:divide-slate-800">
            {group.members.map((member) => {
              const net = balanceFor(member.userId);
              const isLastAdmin = member.memberRole === 'ADMIN' && adminCount <= 1;
              const hasBalance = net !== 0;
              const removeDisabled = !isAdmin || isLastAdmin || hasBalance;
              const reason = isLastAdmin
                ? 'The last group admin cannot be removed.'
                : hasBalance
                  ? 'Settle this member’s outstanding balance first.'
                  : 'Remove member';
              return (
                <li key={member.userId} className="flex flex-wrap items-center gap-3 px-5 py-4">
                  <Avatar name={member.name} />
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <p className="truncate text-sm font-semibold text-slate-900 dark:text-slate-100">{member.name}</p>
                      {member.memberRole === 'ADMIN' ? (
                        <Badge tone="info">
                          <Crown className="h-3 w-3" aria-hidden="true" />
                          Admin
                        </Badge>
                      ) : (
                        <Badge tone="neutral">Member</Badge>
                      )}
                    </div>
                    <p className="truncate text-xs text-slate-500 dark:text-slate-400">
                      {member.email} · joined {formatDate(member.joinedAt)}
                    </p>
                  </div>
                  <div className="text-right">
                    <p className="text-[11px] font-medium uppercase tracking-wide text-slate-400">Net balance</p>
                    <NetBalance minor={net} currency={group.currency} className="text-sm" />
                  </div>
                  {isAdmin && (
                    <Button
                      variant="ghost"
                      size="sm"
                      onClick={() => openRemove(member)}
                      disabled={removeDisabled}
                      title={removeDisabled ? reason : `Remove ${member.name}`}
                      aria-label={`Remove ${member.name}`}
                      className="text-rose-600 hover:bg-rose-50 dark:text-rose-400 dark:hover:bg-rose-950/50"
                    >
                      <UserRoundX className="h-4 w-4" aria-hidden="true" />
                      Remove
                    </Button>
                  )}
                </li>
              );
            })}
          </ul>
        </Card>
      </div>

      <div className="space-y-4">
        {isAdmin ? (
          <Card>
            <CardHeader title="Add a member" subtitle="The person needs a SettleX account" icon={<UserPlus className="h-4 w-4" aria-hidden="true" />} />
            <form onSubmit={onAddMember} noValidate className="space-y-4 p-5">
              {addError && <ErrorBanner message={addError} />}
              <Field label="Email address" htmlFor="add-member-email" hint="You can only add a user who has already registered.">
                <Input
                  id="add-member-email"
                  type="email"
                  placeholder="friend@example.com"
                  value={email}
                  onChange={(event) => setEmail(event.target.value)}
                  invalid={Boolean(addError)}
                />
              </Field>
              <Button type="submit" loading={adding} className="w-full">
                <UserPlus className="h-4 w-4" aria-hidden="true" />
                Add member
              </Button>
            </form>
          </Card>
        ) : (
          <Card className="p-5 text-sm text-slate-500 dark:text-slate-400">
            Only group admins can add or remove members. Ask the group creator if you need a change.
          </Card>
        )}

        <Card className="p-5">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">Safe removal rules</h3>
          <ul className="mt-2 space-y-1.5 text-xs leading-relaxed text-slate-500 dark:text-slate-400">
            <li>• A member can be removed only when their net balance is zero.</li>
            <li>• The last group admin can never be removed.</li>
            <li>• Historical expenses always keep the member’s id, so the ledger stays correct.</li>
          </ul>
        </Card>
      </div>

      <Modal
        open={removeTarget !== null}
        title="Remove member"
        onClose={() => setRemoveTarget(null)}
        footer={
          <>
            <Button variant="secondary" onClick={() => setRemoveTarget(null)}>
              Cancel
            </Button>
            <Button variant="danger" onClick={() => void onConfirmRemove()} loading={removing}>
              Remove member
            </Button>
          </>
        }
      >
        {removeError && (
          <div className="mb-3">
            <ErrorBanner message={removeError} />
          </div>
        )}
        <p className="text-sm text-slate-600 dark:text-slate-300">
          Remove <span className="font-semibold">{removeTarget?.name}</span> from <span className="font-semibold">{group.name}</span>?
          Their past expenses stay in the ledger, and they lose access to this group.
        </p>
      </Modal>
    </div>
  );
}
