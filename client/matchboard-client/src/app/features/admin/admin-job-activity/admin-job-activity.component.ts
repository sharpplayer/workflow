import { CommonModule, DatePipe } from '@angular/common';
import { Component, DestroyRef, ElementRef, HostListener, OnInit, inject, signal } from '@angular/core';
import {
  JobActivityView,
  JobService,
  JobStatus,
  JobStatusLabel,
  JobWithOnePart
} from '../../../core/services/job.service';
import { JobComponent } from '../../job/job/job.component';
import { RealtimeEventsService } from '../../../core/services/realtime-events.service';

@Component({
  selector: 'admin-job-activity',
  standalone: true,
  imports: [CommonModule, DatePipe, JobComponent],
  template: `
    <section class="activity-panel" [class.fullscreen]="fullscreen()">
      <div class="table-scroll">
        <table>
          <thead>
            <tr>
              <th>Due</th>
              <th>Job Ref</th>
              <th>Part</th>
              <th>Status</th>
              <th>
                <div class="active-phase-header">
                  <span>Active Phase</span>
                  <button
                    type="button"
                    class="fullscreen-toggle"
                    (click)="toggleFullscreen()"
                    [attr.aria-label]="fullscreen() ? 'Exit full screen' : 'Expand full screen'"
                    [title]="fullscreen() ? 'Exit full screen' : 'Expand full screen'"
                  >
                    <span class="fullscreen-icon" [class.fullscreen-icon--shrink]="fullscreen()"></span>
                  </button>
                </div>
              </th>
            </tr>
          </thead>
          <tbody>
            @if (loading()) {
              <tr>
                <td colspan="5" class="status-row">Loading activity...</td>
              </tr>
            } @else if (activity().length === 0) {
              <tr>
                <td colspan="5" class="status-row">No active scheduled job parts found.</td>
              </tr>
            } @else {
              @for (item of activity(); track item.operationId) {
                <tr
                  class="activity-row"
                  [class.selected]="isSelectedJob(item)"
                  (click)="openJob(item)">
              <td>{{ item.dueDate | date: 'dd/MM/yyyy' }}</td>
              <td>{{ getJobRef(item.jobNumber) }}</td>
              <td>{{ item.partNumber }} of {{ item.jobParts }}</td>
              <td>
                <span class="timing-status" [ngClass]="getTimingStatusClass(item)">
                  {{ getTimingStatusLabel(item) }}
                </span>
              </td>
              <td>
                    @if (item.status === JobStatus.COMPLETED) {
                      Complete
                    } @else {
                      {{ item.activePhaseName || 'Not started' }}
                    }
                  </td>
                </tr>
              }
            }
          </tbody>
        </table>
      </div>

      @if (errorMessage()) {
        <p class="error">{{ errorMessage() }}</p>
      }

      @if (selectedJob(); as job) {
        <section class="activity-job-detail">
          <job
            [job]="job"
            [viewMode]="'viewable'"
            (schedule)="closeJob()"
            (close)="closeJob()"
            (jobUpdated)="onSelectedJobUpdated($event)">
          </job>
        </section>
      }
    </section>
  `,
  styleUrl: './admin-job-activity.component.css'
})
export class AdminJobActivityComponent implements OnInit {
  protected readonly JobStatus = JobStatus;

  private readonly jobService = inject(JobService);
  private readonly elementRef = inject(ElementRef<HTMLElement>);
  private readonly realtimeEvents = inject(RealtimeEventsService);
  private readonly destroyRef = inject(DestroyRef);

  readonly activity = signal<JobActivityView[]>([]);
  readonly loading = signal(false);
  readonly selectedJob = signal<JobWithOnePart | null>(null);
  readonly loadingJob = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly fullscreen = signal(false);
  private reloadTimer: ReturnType<typeof setTimeout> | null = null;
  private fallbackRefreshTimer: ReturnType<typeof setInterval> | null = null;
  private pendingReload = false;

  async ngOnInit(): Promise<void> {
    const unsubscribe = this.realtimeEvents.subscribeSchedule(event => {
      if (event.affectsActivity) {
        window.matchboardDebug?.('Activity SSE scheduling reload', event);
        this.debounceLoadActivity();
      }
    });

    this.destroyRef.onDestroy(() => {
      unsubscribe();
      this.clearReloadTimer();
      this.clearFallbackRefresh();
    });

    this.startFallbackRefresh();
    await this.loadActivity();
  }

  async toggleFullscreen(): Promise<void> {
    if (this.fullscreen()) {
      await this.exitBrowserFullscreen();
      this.fullscreen.set(false);
      return;
    }

    this.fullscreen.set(true);
    await this.requestBrowserFullscreen();
  }

  @HostListener('document:fullscreenchange')
  onFullscreenChange(): void {
    if (!document.fullscreenElement) {
      this.fullscreen.set(false);
    }
  }

  async loadActivity(): Promise<void> {
    if (this.loading()) {
      this.pendingReload = true;
      window.matchboardDebug?.('Activity reload deferred while loading');
      return;
    }

    this.loading.set(true);
    this.pendingReload = false;
    this.errorMessage.set(null);
    window.matchboardDebug?.('Activity reload started');

    try {
      const activity = await this.jobService.getJobActivity();
      this.activity.set(activity);
      window.matchboardDebug?.('Activity reload completed', {
        rows: activity.length,
        activePhases: activity.map(item => ({
          jobId: item.jobId,
          jobPartId: item.jobPartId,
          activePhaseName: item.activePhaseName,
          activePhaseStatus: item.activePhaseStatus
        }))
      });
    } catch (error) {
      console.error('Failed to load job activity', error);
      window.matchboardDebug?.('Activity reload failed', error);
      this.activity.set([]);
      this.errorMessage.set('Failed to load job activity.');
    } finally {
      this.loading.set(false);

      if (this.pendingReload) {
        this.pendingReload = false;
        this.debounceLoadActivity();
      }
    }
  }

  private debounceLoadActivity(): void {
    this.clearReloadTimer();
    window.matchboardDebug?.('Activity reload debounced');
    this.reloadTimer = setTimeout(() => {
      void this.loadActivity();
    }, 500);
  }

  private clearReloadTimer(): void {
    if (this.reloadTimer == null) {
      return;
    }

    clearTimeout(this.reloadTimer);
    this.reloadTimer = null;
  }

  private startFallbackRefresh(): void {
    this.clearFallbackRefresh();
    this.fallbackRefreshTimer = setInterval(() => {
      if (document.visibilityState === 'visible') {
        void this.silentLoadActivity();
      }
    }, 15000);
  }

  private clearFallbackRefresh(): void {
    if (this.fallbackRefreshTimer == null) {
      return;
    }

    clearInterval(this.fallbackRefreshTimer);
    this.fallbackRefreshTimer = null;
  }

  private async silentLoadActivity(): Promise<void> {
    if (this.loading()) {
      return;
    }

    try {
      const activity = await this.jobService.getJobActivity();
      if (JSON.stringify(activity) !== JSON.stringify(this.activity())) {
        window.matchboardDebug?.('Activity silent refresh changed rows', {
          rows: activity.length
        });
        this.activity.set(activity);
      }
    } catch (error) {
      console.error('Silent activity reload failed', error);
      window.matchboardDebug?.('Activity silent refresh failed', error);
    }
  }

  async openJob(item: JobActivityView): Promise<void> {
    if (this.loadingJob()) {
      return;
    }

    this.loadingJob.set(true);
    this.errorMessage.set(null);

    try {
      const job = await this.jobService.getJobWithOnePart(item.jobId, item.jobPartId);
      this.selectedJob.set(job);
    } catch (error) {
      console.error('Failed to load job activity detail', error);
      this.errorMessage.set('Failed to load job detail.');
    } finally {
      this.loadingJob.set(false);
    }
  }

  closeJob(): void {
    this.selectedJob.set(null);
  }

  isSelectedJob(item: JobActivityView): boolean {
    const job = this.selectedJob();
    return job?.id === item.jobId && job.part.jobPartId === item.jobPartId;
  }

  onSelectedJobUpdated(job: JobWithOnePart): void {
    this.selectedJob.set(job);
    this.debounceLoadActivity();
  }

  getStatus(status: JobStatus): string {
    return JobStatusLabel[status];
  }

  getJobRef(jobNumber: number): string {
    return this.jobService.getJobRef(jobNumber);
  }

  getTimingStatusClass(item: JobActivityView): string {
    return `timing-status--${this.getTimingStatus(item)}`;
  }

  getTimingStatusLabel(item: JobActivityView): string {
    switch (this.getTimingStatus(item)) {
      case 'late-finish':
        return 'Late finish';
      case 'late-start':
        return 'Late start';
      case 'waiting':
        return 'Waiting';
      default:
        return 'Active';
    }
  }

  private getTimingStatus(item: JobActivityView): 'late-finish' | 'late-start' | 'waiting' | 'active' {
    const now = Date.now();
    const plannedStart = this.toTime(item.plannedStartAt);
    const plannedFinish = this.toTime(item.plannedFinishAt);

    if (!item.actualFinishAt && plannedFinish !== null && plannedFinish < now) {
      return 'late-finish';
    }

    if (!item.actualStartAt && plannedStart !== null && plannedStart < now) {
      return 'late-start';
    }

    if (plannedStart !== null && plannedStart > now) {
      return 'waiting';
    }

    return 'active';
  }

  private toTime(value: string | null): number | null {
    if (!value) {
      return null;
    }

    const time = new Date(value).getTime();

    return Number.isFinite(time) ? time : null;
  }

  private async requestBrowserFullscreen(): Promise<void> {
    const panel = this.elementRef.nativeElement.querySelector('.activity-panel') as HTMLElement | null;

    try {
      await (panel ?? document.documentElement).requestFullscreen();
    } catch (error) {
      console.warn('Browser fullscreen request failed', error);
    }
  }

  private async exitBrowserFullscreen(): Promise<void> {
    if (!document.fullscreenElement) {
      return;
    }

    try {
      await document.exitFullscreen();
    } catch (error) {
      console.warn('Browser fullscreen exit failed', error);
    }
  }
}
