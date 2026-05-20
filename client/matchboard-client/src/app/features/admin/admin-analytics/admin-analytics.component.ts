import { Component, OnInit, computed, inject, signal } from '@angular/core';
import {
  JobService,
  JobStatus,
  ScheduledJobPartView
} from '../../../core/services/job.service';
import {
  ProductionBarChartComponent,
  ProductionChartPoint
} from './production-bar-chart.component';

type AnalyticsDay = {
  key: string;
  label: string;
  completedJobs: number;
  operationalMinutes: number;
  expectedOperationalMinutes: number;
};

@Component({
  selector: 'admin-analytics',
  standalone: true,
  imports: [ProductionBarChartComponent],
  template: `
    <section class="analytics-page">
      @if (loading()) {
        <p class="status-message">Loading production analytics...</p>
      } @else if (errorMessage()) {
        <p class="error">{{ errorMessage() }}</p>
      } @else {
        <div class="analytics-grid">
          <production-bar-chart
            title="Jobs completed"
            subtitle="Last 7 days"
            unit="jobs"
            [minimumScale]="10"
            [data]="completedJobsChart()">
          </production-bar-chart>

          <production-bar-chart
            title="Operational minutes"
            subtitle="Actual vs expected"
            unit="minutes"
            [minimumScale]="60"
            [data]="operationalMinutesChart()">
          </production-bar-chart>
        </div>
      }
    </section>
  `,
  styles: [`
    .analytics-page {
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }

    .analytics-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(320px, 1fr));
      gap: 1rem;
      align-items: stretch;
    }

    .status-message,
    .error {
      margin: 0;
      padding: 0.85rem 1rem;
      border-radius: 8px;
      background: #ffffff;
      color: #475569;
      border: 1px solid #dbe1ea;
    }

    .error {
      color: #b91c1c;
      background: #fef2f2;
      border-color: #fecaca;
    }
  `]
})
export class AdminAnalyticsComponent implements OnInit {
  private readonly jobService = inject(JobService);

  readonly days = signal<AnalyticsDay[]>([]);
  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);

  readonly completedJobsChart = computed<ProductionChartPoint[]>(() =>
    this.days().map(day => ({
      label: day.label,
      value: day.completedJobs
    }))
  );

  readonly operationalMinutesChart = computed<ProductionChartPoint[]>(() =>
    this.days().map(day => ({
      label: day.label,
      value: day.operationalMinutes,
      expectedValue: day.expectedOperationalMinutes
    }))
  );

  async ngOnInit(): Promise<void> {
    await this.loadProductionAnalytics();
  }

  private async loadProductionAnalytics(): Promise<void> {
    this.loading.set(true);
    this.errorMessage.set(null);

    const days = this.createLastSevenDays();

    try {
      const schedules = await Promise.all(
        days.map(day => this.jobService.getJobsForScheduleDate(day.key))
      );

      const rows = schedules.flat();

      this.days.set(days.map(day => this.summariseDay(day, rows)));
    } catch (error) {
      console.error('Failed to load analytics', error);
      this.days.set(days);
      this.errorMessage.set('Failed to load production analytics.');
    } finally {
      this.loading.set(false);
    }
  }

  private summariseDay(day: AnalyticsDay, rows: ScheduledJobPartView[]): AnalyticsDay {
    const completedRows = rows.filter(row => this.isCompletedOnDay(row, day.key));

    return {
      ...day,
      completedJobs: new Set(completedRows.map(row => row.jobId)).size,
      operationalMinutes: Math.round(
        completedRows.reduce((total, row) => total + this.getOperationalMinutes(row), 0)
      ),
      expectedOperationalMinutes: completedRows.reduce(
        (total, row) => total + row.plannedMinutes + row.packMinutes,
        0
      )
    };
  }

  private isCompletedOnDay(row: ScheduledJobPartView, dayKey: string): boolean {
    if (!row.actualFinish || row.status !== JobStatus.COMPLETED) {
      return false;
    }

    return this.toDateKey(new Date(row.actualFinish)) === dayKey;
  }

  private getOperationalMinutes(row: ScheduledJobPartView): number {
    if (!row.actualStart || !row.actualFinish) {
      return 0;
    }

    const start = new Date(row.actualStart).getTime();
    const finish = new Date(row.actualFinish).getTime();

    if (!Number.isFinite(start) || !Number.isFinite(finish) || finish <= start) {
      return 0;
    }

    const elapsedMinutes = (finish - start) / 60000;
    return Math.max(0, elapsedMinutes - (row.breakMinutes ?? 0));
  }

  private createLastSevenDays(): AnalyticsDay[] {
    const today = new Date();
    today.setHours(0, 0, 0, 0);

    return Array.from({ length: 7 }, (_, index) => {
      const date = new Date(today);
      date.setDate(today.getDate() - (6 - index));

      return {
        key: this.toDateKey(date),
        label: date.toLocaleDateString('en-GB', { weekday: 'short' }),
        completedJobs: 0,
        operationalMinutes: 0,
        expectedOperationalMinutes: 0
      };
    });
  }

  private toDateKey(date: Date): string {
    const year = date.getFullYear();
    const month = `${date.getMonth() + 1}`.padStart(2, '0');
    const day = `${date.getDate()}`.padStart(2, '0');

    return `${year}-${month}-${day}`;
  }
}
