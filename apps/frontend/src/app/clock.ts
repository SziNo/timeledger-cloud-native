import { InjectionToken } from '@angular/core';

/** The app's clock: a test gives its own instant. */
export const NOW = new InjectionToken<() => Date>('now', {
  factory: () => () => new Date(),
});
