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

  private reloadTimer: ReturnType<typeof setTimeout> | null = null;

  async ngOnInit(): Promise<void> {
    const unsubscribe = this.realtimeEvents.subscribeSchedule(() => {
      this.debounceLoad();
    });

    this.destroyRef.onDestroy(() => {
      unsubscribe();
      this.clearReloadTimer();
    });

    await this.loadDelays();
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

  private async loadDelays(): Promise<void> {
    if (this.loading()) {
      return;
    }

    this.loading.set(true);
    this.errorMessage.set(null);

    try {
      this.delays.set(await this.jobService.getScheduleDelays());
    } catch (error) {
      console.error('Failed to load schedule delays', error);
      this.delays.set([]);
      this.errorMessage.set('Failed to load schedule delays.');
    } finally {
      this.loading.set(false);
    }
  }

  private debounceLoad(): void {
    this.clearReloadTimer();
    this.reloadTimer = setTimeout(() => {
      void this.loadDelays();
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
