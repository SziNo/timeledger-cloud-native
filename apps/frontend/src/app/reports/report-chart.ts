import { Component, computed, input } from '@angular/core';
import { formatMinutes } from '../week/duration';
import { Report, STATES, State } from './reports-api';

/** The colour of a state; the legend names it, so colour is never the only sign. */
export const STATE_COLOURS: Record<State, string> = {
  draft: '#9e9e9e',
  submitted: '#1e88e5',
  approved: '#2e7d32',
  rejected: '#c62828',
};

interface Bar {
  key: string;
  name: string;
  total: string;
  y: number;
  parts: { state: State; x: number; width: number }[];
}

const ROW = 28;
const BAR = 18;
const LABEL = 180;
const WIDTH = 720;

/**
 * Horizontal bars, one per row of the report, split by the week's state. Drawn as SVG by hand:
 * the table beside it holds the numbers, and a chart library would bring 60–200 kB and its own
 * inline styles for a few rectangles.
 */
@Component({
  selector: 'app-report-chart',
  template: `
    <svg
      [attr.viewBox]="'0 0 ' + width + ' ' + height()"
      [attr.height]="height()"
      role="img"
      aria-labelledby="report-chart-title"
      data-testid="chart"
    >
      <title id="report-chart-title">{{ title() }}</title>
      @for (bar of bars(); track bar.key) {
        <g data-testid="bar" [attr.data-key]="bar.key">
          <text
            [attr.x]="label - 8"
            [attr.y]="bar.y + bar_ / 2"
            text-anchor="end"
            dominant-baseline="middle"
          >
            {{ bar.name }}
          </text>
          @for (part of bar.parts; track part.state) {
            <rect
              [attr.x]="part.x"
              [attr.y]="bar.y"
              [attr.width]="part.width"
              [attr.height]="bar_"
              [attr.fill]="colours[part.state]"
              [attr.data-state]="part.state"
            />
          }
          <text
            [attr.x]="label + barArea + 8"
            [attr.y]="bar.y + bar_ / 2"
            dominant-baseline="middle"
          >
            {{ bar.total }}
          </text>
        </g>
      }
    </svg>
    <ul class="legend">
      @for (state of legend(); track state) {
        <li>
          <svg class="swatch" viewBox="0 0 12 12" aria-hidden="true">
            <rect width="12" height="12" rx="2" [attr.fill]="colours[state]" />
          </svg>
          {{ state }}
        </li>
      }
    </ul>
  `,
  styles: `
    svg {
      width: 100%;
      max-width: 60rem;
      font: var(--mat-sys-body-small);
      fill: currentColor;
    }
    .legend {
      display: flex;
      gap: 1rem;
      padding: 0;
      list-style: none;
      text-transform: capitalize;
    }
    .swatch {
      width: 0.75rem;
      height: 0.75rem;
      margin-right: 0.375rem;
      vertical-align: -0.0625rem;
    }
  `,
})
export class ReportChart {
  readonly report = input.required<Report>();
  /** The name of each row, as the table shows it. */
  readonly names = input.required<Map<string, string>>();

  protected readonly width = WIDTH;
  protected readonly label = LABEL;
  protected readonly bar_ = BAR;
  protected readonly barArea = WIDTH - LABEL - 64;
  protected readonly colours = STATE_COLOURS;

  protected readonly legend = computed(() =>
    STATES.filter((s) => this.report().states.includes(s)),
  );
  protected readonly height = computed(() => Math.max(1, this.report().rows.length) * ROW);
  protected readonly title = computed(
    () => `Logged time per ${this.report().groupBy}, split by the state of the week`,
  );
  protected readonly bars = computed<Bar[]>(() => {
    const report = this.report();
    const longest = Math.max(1, ...report.rows.map((row) => row.minutes));
    return report.rows.map((row, i) => {
      let x = LABEL;
      const parts = STATES.filter((state) => (row.byState[state] ?? 0) > 0).map((state) => {
        const width = (row.byState[state] / longest) * this.barArea;
        const part = { state, x, width };
        x += width;
        return part;
      });
      return {
        key: row.key,
        name: this.names().get(row.key) ?? row.name,
        total: formatMinutes(row.minutes),
        y: i * ROW + (ROW - BAR) / 2,
        parts,
      };
    });
  });
}
