import { describe, expect, it } from 'vitest';
import {
  distributeEqually,
  emptyExpenseForm,
  expenseToFormValues,
  validateExpenseForm,
  type ExpenseFormValues,
} from './expenseForm';

const TODAY = '2026-12-22';
const MEMBERS = [10, 20, 30];

function baseValues(overrides: Partial<ExpenseFormValues> = {}): ExpenseFormValues {
  const values = emptyExpenseForm(MEMBERS, TODAY);
  return {
    ...values,
    description: 'Beach dinner',
    amount: '900.00',
    payers: values.payers.map((payer) => (payer.selected ? { ...payer, amount: '900.00' } : payer)),
    ...overrides,
  };
}

describe('distributeEqually', () => {
  it('puts leftover paise on the first participants', () => {
    expect(distributeEqually(10000, 3)).toEqual([3334, 3333, 3333]);
    expect(distributeEqually(1, 3)).toEqual([1, 0, 0]);
    expect(distributeEqually(90000, 3)).toEqual([30000, 30000, 30000]);
  });

  it('sums exactly to the total for any split', () => {
    for (let total = 1; total <= 97; total++) {
      for (let count = 1; count <= 7; count++) {
        const parts = distributeEqually(total, count);
        expect(parts).toHaveLength(count);
        expect(parts.reduce((sum, part) => sum + part, 0)).toBe(total);
      }
    }
  });

  it('returns an empty list for zero participants', () => {
    expect(distributeEqually(100, 0)).toEqual([]);
  });
});

describe('validateExpenseForm', () => {
  it('builds a valid EQUAL payload with integer minor units', () => {
    const result = validateExpenseForm(baseValues(), { currency: 'INR', today: TODAY });
    expect(result.valid).toBe(true);
    expect(result.errors).toEqual({});
    expect(result.amountMinor).toBe(90000);
    expect(result.payload).toEqual({
      description: 'Beach dinner',
      amountMinor: 90000,
      currency: 'INR',
      category: 'FOOD',
      expenseDate: TODAY,
      splitType: 'EQUAL',
      payers: [{ userId: 10, amountMinor: 90000 }],
      participants: [{ userId: 10 }, { userId: 20 }, { userId: 30 }],
    });
  });

  it('rejects a payer sum that does not equal the expense amount', () => {
    const values = baseValues({
      payers: [
        { userId: 10, selected: true, amount: '500.00' },
        { userId: 20, selected: true, amount: '300.00' },
        { userId: 30, selected: false, amount: '' },
      ],
    });
    const result = validateExpenseForm(values, { currency: 'INR', today: TODAY });
    expect(result.valid).toBe(false);
    expect(result.payload).toBeNull();
    expect(result.errors.payers).toContain('add up to 800.00, but the expense is 900.00');
  });

  it('requires at least one payer and one participant', () => {
    const values = baseValues({
      payers: baseValues().payers.map((payer) => ({ ...payer, selected: false, amount: '' })),
      participants: baseValues().participants.map((participant) => ({ ...participant, selected: false })),
    });
    const result = validateExpenseForm(values, { currency: 'INR', today: TODAY });
    expect(result.errors.payers).toBe('Select at least one payer.');
    expect(result.errors.participants).toBe('Select at least one participant.');
  });

  it('validates EXACT splits against the expense amount', () => {
    const bad = baseValues({
      splitType: 'EXACT',
      participants: [
        { userId: 10, selected: true, value: '300.00' },
        { userId: 20, selected: true, value: '300.00' },
        { userId: 30, selected: true, value: '200.00' },
      ],
    });
    const badResult = validateExpenseForm(bad, { currency: 'INR', today: TODAY });
    expect(badResult.valid).toBe(false);
    expect(badResult.errors.participants).toContain('Exact shares add up to 800.00');

    const good = baseValues({
      splitType: 'EXACT',
      participants: [
        { userId: 10, selected: true, value: '300.00' },
        { userId: 20, selected: true, value: '300.00' },
        { userId: 30, selected: true, value: '300.00' },
      ],
    });
    const goodResult = validateExpenseForm(good, { currency: 'INR', today: TODAY });
    expect(goodResult.valid).toBe(true);
    expect(goodResult.payload?.participants).toEqual([
      { userId: 10, amountMinor: 30000 },
      { userId: 20, amountMinor: 30000 },
      { userId: 30, amountMinor: 30000 },
    ]);
  });

  it('converts PERCENTAGE input to basis points and requires exactly 100%', () => {
    const bad = baseValues({
      splitType: 'PERCENTAGE',
      participants: [
        { userId: 10, selected: true, value: '33.33' },
        { userId: 20, selected: true, value: '33.33' },
        { userId: 30, selected: true, value: '33.33' },
      ],
    });
    const badResult = validateExpenseForm(bad, { currency: 'INR', today: TODAY });
    expect(badResult.valid).toBe(false);
    expect(badResult.errors.participants).toContain('99.99%');

    const good = baseValues({
      splitType: 'PERCENTAGE',
      participants: [
        { userId: 10, selected: true, value: '33.33' },
        { userId: 20, selected: true, value: '33.33' },
        { userId: 30, selected: true, value: '33.34' },
      ],
    });
    const goodResult = validateExpenseForm(good, { currency: 'INR', today: TODAY });
    expect(goodResult.valid).toBe(true);
    expect(goodResult.payload?.participants).toEqual([
      { userId: 10, percentageBp: 3333 },
      { userId: 20, percentageBp: 3333 },
      { userId: 30, percentageBp: 3334 },
    ]);
  });

  it('accepts only whole positive units for SHARES', () => {
    const bad = baseValues({
      splitType: 'SHARES',
      participants: [
        { userId: 10, selected: true, value: '1.5' },
        { userId: 20, selected: true, value: '2' },
        { userId: 30, selected: true, value: '3' },
      ],
    });
    const badResult = validateExpenseForm(bad, { currency: 'INR', today: TODAY });
    expect(badResult.valid).toBe(false);
    expect(badResult.errors.participants).toContain('whole number');

    const good = baseValues({
      splitType: 'SHARES',
      participants: [
        { userId: 10, selected: true, value: '1' },
        { userId: 20, selected: true, value: '2' },
        { userId: 30, selected: true, value: '3' },
      ],
    });
    const goodResult = validateExpenseForm(good, { currency: 'INR', today: TODAY });
    expect(goodResult.valid).toBe(true);
    expect(goodResult.payload?.participants).toEqual([
      { userId: 10, sharesUnits: 1 },
      { userId: 20, sharesUnits: 2 },
      { userId: 30, sharesUnits: 3 },
    ]);
  });

  it('rejects empty descriptions, zero amounts and future dates', () => {
    const result = validateExpenseForm(
      baseValues({ description: '   ', amount: '0', expenseDate: '2026-12-23' }),
      { currency: 'INR', today: TODAY },
    );
    expect(result.valid).toBe(false);
    expect(result.errors.description).toBe('Description is required.');
    expect(result.errors.amount).toBe('Amount must be greater than zero.');
    expect(result.errors.expenseDate).toBe('Expense date cannot be in the future.');
  });

  it('requires a correction reason when editing', () => {
    const missing = validateExpenseForm(baseValues(), {
      currency: 'INR',
      today: TODAY,
      requireCorrectionReason: true,
    });
    expect(missing.valid).toBe(false);
    expect(missing.errors.correctionReason).toBe('A correction reason is required for audit history.');

    const withReason = validateExpenseForm(baseValues({ correctionReason: 'Wrong split' }), {
      currency: 'INR',
      today: TODAY,
      requireCorrectionReason: true,
    });
    expect(withReason.valid).toBe(true);
    expect(withReason.payload).toMatchObject({ correctionReason: 'Wrong split', amountMinor: 90000 });
  });
});

describe('expenseToFormValues', () => {
  it('restores payers, participants and percentage values from a stored expense', () => {
    const values = expenseToFormValues(
      {
        description: 'Cab',
        amountMinor: 60000,
        category: 'TRANSPORT',
        expenseDate: '2026-12-20',
        splitType: 'PERCENTAGE',
        payers: [{ userId: 20, amountMinor: 60000 }],
        splits: [
          { userId: 10, shareMinor: 30000, percentageBp: 5000, sharesUnits: null },
          { userId: 20, shareMinor: 30000, percentageBp: 5000, sharesUnits: null },
        ],
      },
      MEMBERS,
    );
    expect(values.amount).toBe('600.00');
    expect(values.splitType).toBe('PERCENTAGE');
    expect(values.payers.find((payer) => payer.userId === 20)).toEqual({ userId: 20, selected: true, amount: '600.00' });
    expect(values.payers.find((payer) => payer.userId === 10)).toEqual({ userId: 10, selected: false, amount: '' });
    expect(values.participants.find((participant) => participant.userId === 10)).toEqual({
      userId: 10,
      selected: true,
      value: '50.00',
    });
    expect(values.participants.find((participant) => participant.userId === 30)).toEqual({
      userId: 30,
      selected: false,
      value: '',
    });

    // Restored values must validate without changes once a correction reason is added.
    const result = validateExpenseForm({ ...values, correctionReason: 'No change check' }, {
      currency: 'INR',
      today: TODAY,
      requireCorrectionReason: true,
    });
    expect(result.valid).toBe(true);
    expect(result.payload?.payers).toEqual([{ userId: 20, amountMinor: 60000 }]);
  });
});
