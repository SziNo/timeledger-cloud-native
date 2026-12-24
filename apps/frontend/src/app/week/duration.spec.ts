import { formatMinutes, parseDuration } from './duration';

describe('durations', () => {
  it('shows hours and minutes', () => {
    expect(formatMinutes(0)).toBe('0:00');
    expect(formatMinutes(5)).toBe('0:05');
    expect(formatMinutes(450)).toBe('7:30');
    expect(formatMinutes(2400)).toBe('40:00');
  });

  it('reads the usual ways of writing a duration', () => {
    expect(parseDuration('1:30')).toBe(90);
    expect(parseDuration(' 0:15 ')).toBe(15);
    expect(parseDuration('1.5')).toBe(90);
    expect(parseDuration('1,5')).toBe(90);
    expect(parseDuration('2h')).toBe(120);
    expect(parseDuration('2')).toBe(120);
    expect(parseDuration('45m')).toBe(45);
    expect(parseDuration('45 min')).toBe(45);
    expect(parseDuration('24:00')).toBe(1440);
  });

  it('refuses what is not a duration of one day at most', () => {
    for (const text of ['', 'abc', '0', '0:00', '1:60', '24:01', '25', '-1', '1.5.5', '1:5']) {
      expect(parseDuration(text), text).toBeNull();
    }
  });
});
