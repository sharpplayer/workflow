import { CommonModule } from '@angular/common';
import { Component, computed, input } from '@angular/core';

export interface ProductionChartPoint {
  label: string;
  value: number;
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
              <div class="bar-value">{{ formatValue(point.value) }}</div>
              <div class="bar-track">
                <div class="bar-fill" [style.height.%]="barHeight(point.value)"></div>
              </div>
              <div class="bar-label">{{ point.label }}</div>
            </div>
          }
        </div>
      </div>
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

    .bar-value,
    .bar-label {
      overflow: hidden;
      color: #475569;
      font-size: 0.75rem;
      text-align: center;
      text-overflow: ellipsis;
      white-space: nowrap;
    }

    .bar-track {
      position: relative;
      width: min(100%, 3.5rem);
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

  readonly chartMax = computed(() => {
    const largest = Math.max(...this.points().map(point => point.value), 0);
    return Math.max(this.minimumScale(), Math.ceil(largest));
  });

  readonly midPoint = computed(() => Math.round(this.chartMax() / 2));

  ariaLabel(): string {
    return this.points()
      .map(point => `${point.label}: ${this.formatValue(point.value)} ${this.unit()}`.trim())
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
