import type { CreateExpenseRequest, ExpenseCategory, SplitInput, SplitType, UpdateExpenseRequest } from '../api/types';
import { minorToInput, parseDecimalToMinor, todayIso } from './format';

export interface PayerDraft {
  userId: number;
  selected: boolean;
  amount: string;
}

export interface ParticipantDraft {
  userId: number;
  selected: boolean;
  /** EXACT: amount in major units; PERCENTAGE: percent text; SHARES: integer units; EQUAL: unused. */
  value: string;
}

export interface ExpenseFormValues {
  description: string;
  amount: string;
  category: ExpenseCategory;
  expenseDate: string;
  splitType: SplitType;
  payers: PayerDraft[];
  participants: ParticipantDraft[];
  correctionReason: string;
}

export interface ExpenseFormOptions {
  currency: string;
  requireCorrectionReason?: boolean;
  today?: string;
}

export interface ExpenseFormResult {
  valid: boolean;
  errors: Record<string, string>;
  payload: CreateExpenseRequest | UpdateExpenseRequest | null;
  amountMinor: number | null;
}

const MAX_AMOUNT_MINOR = 1_000_000_000_000;
const MAX_SHARE_UNITS_TOTAL = 1_000_000;

export function emptyExpenseForm(memberIds: number[], today: string = todayIso()): ExpenseFormValues {
  return {
    description: '',
    amount: '',
    category: 'FOOD',
    expenseDate: today,
    splitType: 'EQUAL',
    payers: memberIds.map((userId, index) => ({ userId, selected: index === 0, amount: '' })),
    participants: memberIds.map((userId) => ({ userId, selected: true, value: '' })),
    correctionReason: '',
  };
}

/** Splits an amount equally into whole minor units; the first `total % n` parts get one extra unit. */
export function distributeEqually(totalMinor: number, count: number): number[] {
  if (count <= 0) return [];
  const base = Math.floor(totalMinor / count);
  const remainder = totalMinor % count;
  return Array.from({ length: count }, (_, index) => base + (index < remainder ? 1 : 0));
}

/**
 * Client-side mirror of the backend ExpenseValidator. It never replaces server validation:
 * the backend remains authoritative and rejects invalid expenses with 422.
 */
export function validateExpenseForm(values: ExpenseFormValues, options: ExpenseFormOptions): ExpenseFormResult {
  const errors: Record<string, string> = {};
  const today = options.today ?? todayIso();

  const description = values.description.trim();
  if (!description) {
    errors.description = 'Description is required.';
  } else if (description.length > 255) {
    errors.description = 'Description must be 255 characters or fewer.';
  }

  const amountMinor = values.amount.trim() === '' ? null : parseDecimalToMinor(values.amount);
  if (amountMinor === null) {
    errors.amount = 'Enter a valid amount with up to 2 decimals (for example 1250.50).';
  } else if (amountMinor <= 0) {
    errors.amount = 'Amount must be greater than zero.';
  } else if (amountMinor > MAX_AMOUNT_MINOR) {
    errors.amount = 'Amount is too large.';
  }

  if (!values.expenseDate) {
    errors.expenseDate = 'Expense date is required.';
  } else if (values.expenseDate > today) {
    errors.expenseDate = 'Expense date cannot be in the future.';
  }

  // ----- Payers -----
  const payers: { userId: number; amountMinor: number }[] = [];
  const selectedPayers = values.payers.filter((payer) => payer.selected);
  if (selectedPayers.length === 0) {
    errors.payers = 'Select at least one payer.';
  } else {
    let payerSum = 0;
    let payerError = false;
    for (const payer of selectedPayers) {
      const minor = parseDecimalToMinor(payer.amount);
      if (minor === null || minor <= 0) {
        errors.payers = 'Enter an amount greater than zero for every selected payer.';
        payerError = true;
        break;
      }
      payerSum += minor;
      payers.push({ userId: payer.userId, amountMinor: minor });
    }
    if (!payerError && amountMinor !== null && amountMinor > 0 && payerSum !== amountMinor) {
      errors.payers = `Payer amounts add up to ${minorToInput(payerSum)}, but the expense is ${minorToInput(amountMinor)}.`;
    }
  }

  // ----- Participants -----
  const selectedParticipants = values.participants.filter((participant) => participant.selected);
  const participants: SplitInput[] = [];
  if (selectedParticipants.length === 0) {
    errors.participants = 'Select at least one participant.';
  } else if (values.splitType === 'EQUAL') {
    for (const participant of selectedParticipants) {
      participants.push({ userId: participant.userId });
    }
  } else if (values.splitType === 'EXACT') {
    let shareSum = 0;
    let shareError = false;
    for (const participant of selectedParticipants) {
      const minor = parseDecimalToMinor(participant.value);
      if (minor === null) {
        errors.participants = 'Enter an amount (0 or more) for every selected participant.';
        shareError = true;
        break;
      }
      shareSum += minor;
      participants.push({ userId: participant.userId, amountMinor: minor });
    }
    if (!shareError && amountMinor !== null && amountMinor > 0 && shareSum !== amountMinor) {
      errors.participants = `Exact shares add up to ${minorToInput(shareSum)}, but the expense is ${minorToInput(amountMinor)}.`;
    }
  } else if (values.splitType === 'PERCENTAGE') {
    let bpSum = 0;
    let percentError = false;
    for (const participant of selectedParticipants) {
      // Percent with 2 decimals parsed as minor units gives basis points directly: "33.33" -> 3333.
      const bp = parseDecimalToMinor(participant.value);
      if (bp === null || bp > 10_000) {
        errors.participants = 'Enter a percentage between 0 and 100 (up to 2 decimals) for every selected participant.';
        percentError = true;
        break;
      }
      bpSum += bp;
      participants.push({ userId: participant.userId, percentageBp: bp });
    }
    if (!percentError && bpSum !== 10_000) {
      errors.participants = `Percentages add up to ${(bpSum / 100).toFixed(2)}%, but they must add up to 100%.`;
    }
  } else if (values.splitType === 'SHARES') {
    let unitSum = 0;
    let unitError = false;
    for (const participant of selectedParticipants) {
      const text = participant.value.trim();
      if (!/^\d+$/.test(text) || Number(text) <= 0) {
        errors.participants = 'Enter a whole number greater than zero for every selected participant.';
        unitError = true;
        break;
      }
      const units = Number(text);
      unitSum += units;
      participants.push({ userId: participant.userId, sharesUnits: units });
    }
    if (!unitError && unitSum > MAX_SHARE_UNITS_TOTAL) {
      errors.participants = 'Total share units must not exceed 1,000,000.';
    }
  }

  if (options.requireCorrectionReason) {
    const reason = values.correctionReason.trim();
    if (!reason) {
      errors.correctionReason = 'A correction reason is required for audit history.';
    } else if (reason.length > 300) {
      errors.correctionReason = 'Reason must be 300 characters or fewer.';
    }
  }

  const valid = Object.keys(errors).length === 0;
  if (!valid || amountMinor === null) {
    return { valid: false, errors, payload: null, amountMinor };
  }

  const base: CreateExpenseRequest = {
    description,
    amountMinor,
    currency: options.currency,
    category: values.category,
    expenseDate: values.expenseDate,
    splitType: values.splitType,
    payers,
    participants,
  };
  if (options.requireCorrectionReason) {
    const payload: UpdateExpenseRequest = { ...base, correctionReason: values.correctionReason.trim() };
    return { valid: true, errors, payload, amountMinor };
  }
  return { valid: true, errors, payload: base, amountMinor };
}

/** Converts a stored expense back into editable form values. */
export function expenseToFormValues(expense: {
  description: string;
  amountMinor: number;
  category: ExpenseCategory;
  expenseDate: string;
  splitType: SplitType;
  payers: { userId: number; amountMinor: number }[];
  splits: { userId: number; shareMinor: number; percentageBp: number | null; sharesUnits: number | null }[];
}, memberIds: number[]): ExpenseFormValues {
  const payerMap = new Map(expense.payers.map((payer) => [payer.userId, payer.amountMinor]));
  const splitMap = new Map(expense.splits.map((split) => [split.userId, split]));
  const ids = Array.from(new Set([...memberIds, ...expense.payers.map((p) => p.userId), ...expense.splits.map((s) => s.userId)]));

  return {
    description: expense.description,
    amount: minorToInput(expense.amountMinor),
    category: expense.category,
    expenseDate: expense.expenseDate,
    splitType: expense.splitType,
    payers: ids.map((userId) => ({
      userId,
      selected: payerMap.has(userId),
      amount: payerMap.has(userId) ? minorToInput(payerMap.get(userId)!) : '',
    })),
    participants: ids.map((userId) => {
      const split = splitMap.get(userId);
      let value = '';
      if (split) {
        if (expense.splitType === 'EXACT') value = minorToInput(split.shareMinor);
        else if (expense.splitType === 'PERCENTAGE') value = minorToInput(split.percentageBp ?? 0);
        else if (expense.splitType === 'SHARES') value = String(split.sharesUnits ?? 0);
      }
      return { userId, selected: split !== undefined, value };
    }),
    correctionReason: '',
  };
}
