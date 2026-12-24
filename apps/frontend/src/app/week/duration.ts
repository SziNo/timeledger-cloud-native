/** "7:30" for 450 minutes: hours and minutes, the way time sheets are read. */
export function formatMinutes(minutes: number): string {
  const sign = minutes < 0 ? '-' : '';
  const abs = Math.abs(minutes);
  return `${sign}${Math.floor(abs / 60)}:${String(abs % 60).padStart(2, '0')}`;
}

/**
 * Minutes from what a person types: "1:30", "1.5" or "1,5" (hours, either decimal sign), "90m",
 * "2h". Null if it is not a duration. The API rounds it to the tenant's unit.
 */
export function parseDuration(text: string): number | null {
  const value = text.trim().toLowerCase();
  let match = /^(\d{1,2}):([0-5]\d)$/.exec(value);
  if (match) {
    return positive(Number(match[1]) * 60 + Number(match[2]));
  }
  match = /^(\d{1,3})\s*m(in)?$/.exec(value);
  if (match) {
    return positive(Number(match[1]));
  }
  match = /^(\d{1,2}(?:[.,]\d{1,2})?)\s*h?$/.exec(value);
  if (match) {
    return positive(Math.round(Number(match[1].replace(',', '.')) * 60));
  }
  return null;
}

function positive(minutes: number): number | null {
  return minutes > 0 && minutes <= 24 * 60 ? minutes : null;
}
