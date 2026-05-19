import { Component, DestroyRef, computed, effect, inject, input, output, signal } from '@angular/core';
import { JobService, JobStatus, JobStatusLabel, ScheduledJobPhase } from '../../../core/services/job.service';
import { ScheduleChangedEvent, RealtimeEventsService } from '../../../core/services/realtime-events.service';

@Component({
  selector: 'phase-list',
  standalone: true,
template: `
  <table>
    <colgroup>
      <col style="width: 100px">
      <col style="width: 100px">
      <col style="width: 200px">
      <col style="width: 100px">
      <col style="width: 150px">
      @if (showMachineColumn()) {
        <col style="width: 120px">
      }
      <col style="width: 200px">
      <col style="width: 100px">
      @if (showRequiredByColumn()) {
        <col style="width: 110px">
      }
    </colgroup>
    <thead>
      <tr>
        <th>Job Ref</th>
        <th>Part</th>
        <th>Product</th>
        <th>Quantity</th>
        <th>Phase</th>
        @if (showMachineColumn()) {
          <th>Machine</th>
        }
        <th>Special Instruction</th>
        <th>Status</th>
        @if (showRequiredByColumn()) {
          <th>Required By</th>
        }
      </tr>
    </thead>
    <tbody>
      @if (phases().length > 0) {
        @for (phase of phases(); track trackPhase($index, phase); let i = $index) {
          <tr
            class="phase-row"
            tabindex="0"
            (click)="selectPhase(phase)"
            (keydown.enter)="selectPhase(phase)"
            (keydown.space)="selectPhase(phase); $event.preventDefault()"
          >
            <td>{{ getJobRef(phase.jobNumber) }}</td>
            <td>{{ phase.partNumber }} of {{ phase.jobParts }}</td>
            <td class="nowrap">
              {{ phase.name }} ({{ phase.oldName }})
            </td>
            <td>{{ phase.quantity }}</td>
            <td>{{ phase.phaseDescription }}</td>
            @if (showMachineColumn()) {
              <td>{{ phase.machineName }}</td>
            }
            <td>{{ phase.specialInstruction }}</td>
            <td>{{ statusLabel(phase.phaseStatus) }}</td>
            @if (showRequiredByColumn()) {
              <td>{{ requiredBy(phase) }}</td>
            }
          </tr>
        }
      } @else {
        <tr>
          <td [attr.colspan]="emptyColspan()">
            No scheduled phases found.
          </td>
        </tr>
      }
    </tbody>
  </table>
  `,
  styleUrl : './phase-list.component.css'
})
export class PhaseListComponent {
  readonly role = input.required<string>();
  readonly date = input<string | null>(null);
  readonly phaseSelected = output<ScheduledJobPhase>();

  private readonly jobService = inject(JobService);
  private readonly realtimeEvents = inject(RealtimeEventsService);
  private readonly destroyRef = inject(DestroyRef);

  phases = signal<ScheduledJobPhase[]>([]);
  showRequiredByColumn = computed(() =>
    this.phases().some(phase => this.shouldShowRequiredBy(phase))
  );
  showMachineColumn = computed(() =>
    this.phases().some(phase => !!phase.machineName)
  );

  constructor() {
    effect(async () => {
      await this.loadPhases();
    });

    const unsubscribe = this.realtimeEvents.subscribeSchedule(event => {
      if (this.isRelevantScheduleEvent(event)) {
        this.debounceLoadPhases();
      }
    });

    this.destroyRef.onDestroy(() => {
      unsubscribe();
      this.clearReloadTimer();
    });
  }

  statusLabel(status : JobStatus){
    return JobStatusLabel[status];
  }

  getJobRef(job : number){
    return this.jobService.getJobRef(job);
  }

  trackPhase(index: number, phase: ScheduledJobPhase): string {
    return `${phase.jobId}:${phase.jobPartId}:${phase.jobPartPhaseId}:${phase.machineId ?? 'none'}`;
  }

  selectPhase(phase: ScheduledJobPhase): void {
    this.phaseSelected.emit(phase);
  }

  private async loadPhases(): Promise<void> {
    const result = await this.jobService.getJobScheduledPhases(
      this.date(),
      this.role()
    );

    this.phases.set(result.scheduled ?? []);
  }

  private reloadTimer: ReturnType<typeof setTimeout> | null = null;

  private debounceLoadPhases(): void {
    this.clearReloadTimer();
    this.reloadTimer = setTimeout(() => {
      void this.loadPhases();
    }, 500);
  }

  private clearReloadTimer(): void {
    if (this.reloadTimer == null) {
      return;
    }

    clearTimeout(this.reloadTimer);
    this.reloadTimer = null;
  }

  private isRelevantScheduleEvent(event: ScheduleChangedEvent): boolean {
    const roles = event.roles ?? [];
    const selectedRoles = this.role()
      .split(',')
      .map(role => role.trim())
      .filter(role => role.length > 0);

    if (roles.length > 0 && !selectedRoles.some(role => roles.includes(role))) {
      return false;
    }

    const date = this.date();
    return !date || !event.scheduledDate || event.scheduledDate === date;
  }

  requiredBy(phase: ScheduledJobPhase): string {
    if (!this.shouldShowRequiredBy(phase)) {
      return '';
    }

    return this.formatTime(phase.plannedStartAt);
  }

  emptyColspan(): number {
    return 7
      + (this.showMachineColumn() ? 1 : 0)
      + (this.showRequiredByColumn() ? 1 : 0);
  }

  private shouldShowRequiredBy(phase: ScheduledJobPhase): boolean {
    return !!phase.plannedStartAt
      && !phase.actualStartAt
      && phase.phaseStatus !== JobStatus.COMPLETED;
  }

  private formatTime(value: string | null): string {
    if (!value) {
      return '';
    }

    const match = value.match(/T(\d{2}:\d{2})/);
    if (match) {
      return match[1];
    }

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) {
      return '';
    }

    return date.toLocaleTimeString([], {
      hour: '2-digit',
      minute: '2-digit'
    });
  }
}
