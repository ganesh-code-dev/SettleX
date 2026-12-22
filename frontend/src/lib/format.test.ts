import { describe, expect, it } from 'vitest';
import {
  formatMonth,
  formatMoney,
  formatPercentBps,
  formatSignedMoney,
  initials,
  minorToInput,
  parseDecimalToMinor,
} from './format';

describe('parseDecimalToMinor', () => {
  it('parses whole and decimal amounts without floating point arithmetic', () => {
    expect(parseDecimalToMinor('1250.50')).toBe(125050);
    expect(parseDecimalToMinor('12.5')).toBe(1250);
    expect(parseDecimalToMinor('0.01')).toBe(1);
    expect(parseDecimalToMinor('100')).toBe(10000);
    expect(parseDecimalToMinor(' 42.00 ')).toBe(4200);
  });

  it('rejects more than two decimals, negatives and junk', () => {
    expect(parseDecimalToMinor('12.345')).toBeNull();
    expect(parseDecimalToMinor('-5')).toBeNull();
    expect(parseDecimalToMinor('abc')).toBeNull();
    expect(parseDecimalToMinor('')).toBeNull();
    expect(parseDecimalToMinor('1e3')).toBeNull();
    expect(parseDecimalToMinor('.50')).toBeNull();
  });

  it('avoids the classic 0.1 + 0.2 float error', () => {
    // 0.1 and 0.2 as integers: 10 + 20 must be exactly 30 paise (3 tenths of a paise -> 0.30).
    expect((parseDecimalToMinor('0.10') ?? 0) + (parseDecimalToMinor('0.20') ?? 0)).toBe(30);
  });
});

describe('minorToInput', () => {
  it('converts minor units back to an editable 2-decimal string', () => {
    expect(minorToInput(1250)).toBe('12.50');
    expect(minorToInput(5)).toBe('0.05');
    expect(minorToInput(0)).toBe('0.00');
    expect(minorToInput(100000)).toBe('1000.00');
  });

  it('round-trips with parseDecimalToMinor', () => {
    for (const value of [1, 99, 100, 125050, 999999]) {
      expect(parseDecimalToMinor(minorToInput(value))).toBe(value);
    }
  });
});

describe('formatting helpers', () => {
  it('formats money from integer minor units', () => {
    expect(formatMoney(162500, 'INR')).toContain('1,625.00');
    expect(formatMoney(0, 'USD')).toContain('0.00');
  });

  it('formats signed money', () => {
    expect(formatSignedMoney(162500, 'INR').startsWith('+')).toBe(true);
    expect(formatSignedMoney(-37500, 'INR').startsWith('-')).toBe(true);
    expect(formatSignedMoney(0, 'INR').startsWith('+')).toBe(false);
    expect(formatSignedMoney(0, 'INR').startsWith('-')).toBe(false);
  });

  it('formats basis points as percentages', () => {
    expect(formatPercentBps(10000)).toBe('100%');
    expect(formatPercentBps(5000)).toBe('50%');
    expect(formatPercentBps(3333)).toBe('33.33%');
    expect(formatPercentBps(6154)).toBe('61.54%');
  });

  it('formats month keys and initials', () => {
    expect(formatMonth('2026-12')).toBe('Dec 2026');
    expect(formatMonth('2026-01')).toBe('Jan 2026');
    expect(initials('Asha Rao')).toBe('AR');
    expect(initials('Rahul')).toBe('RA');
    expect(initials('  ')).toBe('?');
  });
});
