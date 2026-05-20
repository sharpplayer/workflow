import { CommonModule } from '@angular/common';
import { Component, computed, input } from '@angular/core';

export interface ProductionChartPoint {
  label: string;
  value: number;
  expectedValue?: number;
}

@Component({
  selector: 'production-bar-chart',
  standalone: true,
  imports: [CommonModule],
  template: `
    <section class="chart-panel">
      <div class="chart-heading">
        <h2>{{ title() }}</h2>
        <span>{{ subtitle() }}</span>
      </div>

      <div class="chart-area" [style.--chart-max]="chartMax()">
        <div class="chart-scale" aria-hidden="true">
          <span>{{ chartMax() }}</span>
          <span>{{ midPoint() }}</span>
          <span>0</span>
        </div>

        <div class="bars" role="img" [attr.aria-label]="ariaLabel()">
          @for (point of points(); track point.label) {
            <div class="bar-column">
              <div class="bar-values" [class.has-expected]="hasExpectedValues()">
                <span>{{ formatValue(point.value) }}</span>
                @if (hasExpectedValues()) {
                  <span>{{ formatValue(point.expectedValue ?? 0) }}</span>
                }
              </div>
              <div class="bar-group" [class.has-expected]="hasExpectedValues()">
                <div class="bar-track">
                  <div
                    class="bar-fill actual"
                    title="Actual"
                    [style.height.%]="barHeight(point.value)">
                  </div>
                </div>
                @if (hasExpectedValues()) {
                  <div class="bar-track">
                    <div
                      class="bar-fill expected"
                      title="Expected"
                      [style.height.%]="barHeight(point.expectedValue ?? 0)">
                    </div>
                  </div>
                }
              </div>
              <div class="bar-label">{{ point.label }}</div>
            </div>
          }
        </div>
      </div>

      @if (hasExpectedValues()) {
        <div class="chart-legend" aria-hidden="true">
          <span><i class="legend-swatch actual"></i>Actual</span>
          <span><i class="legend-swatch expected"></i>Expected</span>
        </div>
      }
    </section>
  `,
  styles: [`
    .chart-panel {
      min-width: 0;
      padding: 1rem;
      border: 1px solid #dbe1ea;
      border-radius: 8px;
      background: #ffffff;
      box-shadow: 0 1px 2px rgba(15, 23, 42, 0.06);
    }

    .chart-heading {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: 1rem;
      margin-bottom: 1rem;
    }

    .chart-heading h2 {
      margin: 0;
      color: #111827;
      font-size: 1rem;
      font-weight: 700;
    }

    .chart-heading span {
      color: #64748b;
      font-size: 0.85rem;
      white-space: nowrap;
    }

    .chart-area {
      display: grid;
      grid-template-columns: 2.5rem 1fr;
      gap: 0.75rem;
      min-height: 260px;
    }

    .chart-scale {
      display: flex;
      flex-direction: column;
      justify-content: space-between;
      padding: 1.35rem 0 1.45rem;
      color: #64748b;
      font-size: 0.75rem;
      text-align: right;
    }

    .bars {
      display: grid;
      grid-template-columns: repeat(7, minmax(2.25rem, 1fr));
      gap: 0.75rem;
      min-width: 0;
      border-bottom: 1px solid #cbd5e1;
      background:
        linear-gradient(to bottom, #eef2f7 1px, transparent 1px) 0 1.35rem / 100% calc((100% - 2.8rem) / 2);
    }

    .bar-column {
      display: grid;
      grid-template-rows: 1.2rem 1fr 1.25rem;
      gap: 0.25rem;
      min-width: 0;
      align-items: end;
    }

    .bar-values,
    .bar-label {
      overflow: hidden;
      color: #475569;
      font-size: 0.75rem;
      text-align: center;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .bar-values {
      display: grid;
      grid-template-columns: 1fr;
      gap: 0.15rem;
    }

    .bar-values.has-expected {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }

    .bar-group {
      display: grid;
      grid-template-columns: minmax(0, 1fr);
      gap: 0.25rem;
      width: min(100%, 3.5rem);
      height: 100%;
      justify-self: center;
      align-items: end;
    }

    .bar-group.has-expected {
      grid-template-columns: repeat(2, minmax(0, 1fr));
    }

    .bar-track {
      position: relative;
      width: 100%;
      height: 100%;
      justify-self: center;
      border-radius: 6px 6px 0 0;
      background: #f1f5f9;
      overflow: hidden;
    }

    .bar-fill {
      position: absolute;
      right: 0;
      bottom: 0;
      left: 0;
      min-height: 2px;
      border-radius: 6px 6px 0 0;
      background: linear-gradient(180deg, #14b8a6 0%, #2563eb 100%);
    }

    .bar-fill.expected {
      background: linear-gradient(180deg, #f59e0b 0%, #dc2626 100%);
    }

    .chart-legend {
      display: flex;
      justify-content: flex-end;
      gap: 0.75rem;
      margin-top: 0.75rem;
      color: #475569;
      font-size: 0.75rem;
    }

    .chart-legend span {
      display: inline-flex;
      align-items: center;
      gap: 0.35rem;
    }

    .legend-swatch {
      width: 0.75rem;
      height: 0.75rem;
      border-radius: 2px;
      background: linear-gradient(180deg, #14b8a6 0%, #2563eb 100%);
    }

    .legend-swatch.expected {
      background: linear-gradient(180deg, #f59e0b 0%, #dc2626 100%);
    }

    @media (max-width: 720px) {
      .chart-heading {
        align-items: flex-start;
        flex-direction: column;
        gap: 0.25rem;
      }

      .chart-area {
        grid-template-columns: 2rem 1fr;
      }

      .bars {
        gap: 0.4rem;
      }
    }
  `]
})
export class ProductionBarChartComponent {
  readonly title = input.required<string>();
  readonly subtitle = input('');
  readonly unit = input('');
  readonly minimumScale = input(10);
  readonly data = input<ProductionChartPoint[]>([]);

  readonly points = computed(() => this.data());
  readonly hasExpectedValues = computed(() =>
    this.points().some(point => point.expectedValue !== undefined)
  );

  readonly chartMax = computed(() => {
    const values = this.points().flatMap(point => [
      point.value,
      point.expectedValue ?? 0
    ]);
    const largest = Math.max(...values, 0);
    return Math.max(this.minimumScale(), Math.ceil(largest));
  });

  readonly midPoint = computed(() => Math.round(this.chartMax() / 2));

  ariaLabel(): string {
    return this.points()
      .map(point => {
        const actualLabel = `${point.label}: actual ${this.formatValue(point.value)} ${this.unit()}`.trim();
        if (point.expectedValue === undefined) {
          return actualLabel;
        }

        return `${actualLabel}, expected ${this.formatValue(point.expectedValue)} ${this.unit()}`.trim();
      })
      .join(', ');
  }

  barHeight(value: number): number {
    if (this.chartMax() <= 0 || value <= 0) {
      return 0;
    }

    return Math.min(100, (value / this.chartMax()) * 100);
  }

  formatValue(value: number): string {
    return Number.isInteger(value) ? value.toString() : value.toFixed(1);
  }
}
