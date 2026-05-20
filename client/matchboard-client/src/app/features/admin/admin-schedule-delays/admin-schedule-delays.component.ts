import { CommonModule, DatePipe } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { JobService, ScheduleDelayView } from '../../../core/services/job.service';
import { RealtimeEventsService } from '../../../core/services/realtime-events.service';

@Component({
  selector: 'admin-schedule-delays',
  standalone: true,
  imports: [CommonModule, DatePipe],
  template: `
    <table>
      <thead>
        <tr>
          <th>Delayed</th>
          <th>Machine</th>
          <th>Reason</th>
          <th>Old Planned Start</th>
          <th>New Planned Start</th>
          <th>Variance</th>
        </tr>
      </thead>
      <tbody>
        @if (loading()) {
          <tr>
            <td colspan="6" class="status-row">Loading delays...</td>
          </tr>
        } @else if (delays().length === 0) {
          <tr>
            <td colspan="6" class="status-row">No delays found.</td>
          </tr>
        } @else {
          @for (delay of delays(); track $index) {
            <tr>
              <td>{{ delay.delayedAt | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
              <td>{{ delay.machine }}</td>
              <td>{{ delay.reason }}</td>
              <td>{{ delay.oldPlannedStartAt | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
              <td>{{ delay.newPlannedStartAt | date: 'dd/MM/yyyy HH:mm:ss' }}</td>
              <td>
                <span
                  class="variance-badge"
                  [class.variance-negative]="getVarianceSeconds(delay) < 0"
                  [class.variance-positive]="getVarianceSeconds(delay) >= 0"
                >
                  {{ formatVariance(delay) }}
                </span>
              </td>
            </tr>
          }
        }
      </tbody>
    </table>

    @if (errorMessage()) {
      <p class="error">{{ errorMessage() }}</p>
    }

    <div class="pager">
      <a
        href=""
        (click)="previousPage($event)"
        [class.disabled]="!canGoPrevious() || loading()"
        [attr.aria-disabled]="!canGoPrevious() || loading()"
      >
        Previous
      </a>

      <span class="page-info">
        Showing {{ delays().length }} delay{{ delays().length === 1 ? '' : 's' }}
      </span>

      <a
        href=""
        (click)="nextPage($event)"
        [class.disabled]="!canGoNext() || loading()"
        [attr.aria-disabled]="!canGoNext() || loading()"
      >
        Next
      </a>
    </div>
  `,
  styleUrl: './admin-schedule-delays.component.css'
})
export class AdminScheduleDelaysComponent implements OnInit {
  private readonly jobService = inject(JobService);
  private readonly realtimeEvents = inject(RealtimeEventsService);
  private readonly destroyRef = inject(DestroyRef);

  delays = signal<ScheduleDelayView[]>([]);
  loading = signal(false);
  errorMessage = signal<string | null>(null);
  canGoPrevious = signal(false);
  canGoNext = signal(false);

  readonly pageSize = 50;

  private currentToDelayedAt: string | null = null;
  private previousCursors: Array<string | null> = [];
  private reloadTimer: ReturnType<typeof setTimeout> | null = null;

  async ngOnInit(): Promise<void> {
    const unsubscribe = this.realtimeEvents.subscribeSchedule(() => {
      this.debounceLoad();
    });

    this.destroyRef.onDestroy(() => {
      unsubscribe();
      this.clearReloadTimer();
    });

    await this.loadPage(null);
  }

  async nextPage(event: Event): Promise<void> {
    event.preventDefault();

    if (!this.canGoNext() || this.loading() || this.delays().length === 0) {
      return;
    }

    const oldestDelay = this.delays()[this.delays().length - 1].delayedAt;

    this.previousCursors.push(this.currentToDelayedAt);
    await this.loadPage(oldestDelay);
  }

  async previousPage(event: Event): Promise<void> {
    event.preventDefault();

    if (!this.canGoPrevious() || this.loading()) {
      return;
    }

    const previousToDelayedAt = this.previousCursors.pop() ?? null;
    await this.loadPage(previousToDelayedAt);
  }

  getVarianceSeconds(delay: ScheduleDelayView): number {
    if (delay.oldPlannedStartAt == null || delay.newPlannedStartAt == null) {
      return 0;
    }

    const oldStart = new Date(delay.oldPlannedStartAt).getTime();
    const newStart = new Date(delay.newPlannedStartAt).getTime();

    if (Number.isNaN(oldStart) || Number.isNaN(newStart)) {
      return 0;
    }

    return Math.round((oldStart - newStart) / 1000);
  }

  formatVariance(delay: ScheduleDelayView): string {
    const seconds = this.getVarianceSeconds(delay);
    const sign = seconds < 0 ? '-' : '+';
    const absSeconds = Math.abs(seconds);
    const hours = Math.floor(absSeconds / 3600);
    const minutes = Math.floor((absSeconds % 3600) / 60);
    const remainingSeconds = absSeconds % 60;

    if (hours > 0) {
      return `${sign}${hours}h ${minutes}m ${remainingSeconds}s`;
    }

    if (minutes > 0) {
      return `${sign}${minutes}m ${remainingSeconds}s`;
    }

    return `${sign}${remainingSeconds}s`;
  }

  private async loadPage(toDelayedAt: string | null): Promise<void> {
    if (this.loading()) {
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    try {
      const delays = await this.jobService.getScheduleDelays(toDelayedAt, this.pageSize);
      this.delays.set(delays);
      this.currentToDelayedAt = toDelayedAt;
      this.canGoPrevious.set(this.previousCursors.length > 0);
      this.canGoNext.set(delays.length > 0);
    } catch (error) {
      console.error('Failed to load schedule delays', error);
      this.delays.set([]);
      this.canGoNext.set(false);
      this.canGoPrevious.set(this.previousCursors.length > 0);
      this.errorMessage.set('Failed to load schedule delays.');
    } finally {
      this.loading.set(false);
    }
  }

  private debounceLoad(): void {
    this.clearReloadTimer();
    this.reloadTimer = setTimeout(() => {
      void this.loadPage(this.currentToDelayedAt);
    }, 500);
  }

  private clearReloadTimer(): void {
    if (this.reloadTimer == null) {
      return;
    }

    clearTimeout(this.reloadTimer);
    this.reloadTimer = null;
  }
}
