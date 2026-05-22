import {
  Component,
  DestroyRef,
  OnInit,
  OnChanges,
  SimpleChanges,
  inject,
  signal,
  input,
  LOCALE_ID
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';

import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatIconModule } from '@angular/material/icon';
import { MatSelectModule } from '@angular/material/select';
import {
  MAT_DATE_FORMATS,
  MAT_DATE_LOCALE
} from '@angular/material/core';
import { MatDatepickerModule } from '@angular/material/datepicker';
import {
  MatMomentDateModule,
  MAT_MOMENT_DATE_ADAPTER_OPTIONS
} from '@angular/material-moment-adapter';

import moment, { Moment } from 'moment';

import {
  JobService,
  JobStatus,
  JobStatusLabel,
  ScheduledJobPartView,
  JobPartParam,
  ParamStatus
} from '../../../core/services/job.service';
import {
  ConfigService,
  MachineInput
} from '../../../core/services/config.service';
import { UK_DATE_FORMATS } from '../../admin/admin-phase-param/admin-phase-param.component';
import { JobPhaseParamComponent } from '../job-phase-param/job-phase-param.component';
import { DeviceService } from '../../../core/services/device.service';
import { AuthService } from '../../../core/services/auth.service';
import { RealtimeEventsService, ScheduleChangedEvent } from '../../../core/services/realtime-events.service';

@Component({
  selector: 'schedule-list',
  standalone: true,
  imports: [
    CommonModule,
    FormsModule,
    MatFormFieldModule,
    MatInputModule,
    MatIconModule,
    MatSelectModule,
    MatDatepickerModule,
    MatMomentDateModule,
    JobPhaseParamComponent
  ],
  providers: [
    { provide: LOCALE_ID, useValue: 'en-GB' },
    { provide: MAT_DATE_LOCALE, useValue: 'en-GB' },
    { provide: MAT_DATE_FORMATS, useValue: UK_DATE_FORMATS },
    { provide: MAT_MOMENT_DATE_ADAPTER_OPTIONS, useValue: { useUtc: false } }
  ],
  template: `
    <div class="schedule-list-container">
      @if (machineName()) {
        <h2>{{ machineName() }}</h2>
      }

      @if (rescheduleError()) {
        <div class="error-message">{{ rescheduleError() }}</div>
      }

      <table>
        <thead>
          <tr>
            <th class="date-column">Due Date</th>
            <th>Ref</th>
            <th>Part</th>
            <th>Product</th>
            <th>Qty</th>
            <th>Material</th>
            <th>P/L</th>
            <th class="dimensions-column">Dims</th>
            <th>Th.</th>
            <th class="wrap-heading time-column">Setup Time</th>
            <th class="wrap-heading time-column">Target Start</th>
            <th class="time-column">Break</th>
            <th class="wrap-heading time-column">Target End</th>
            <th class="wrap-heading time-column">Actual Start</th>

            @if (showFirstOffColumn()) {
              <th class="wrap-heading time-column">First Off</th>
            }

            @if (showRpiColumn()) {
              <th class="rpi-column">RPI</th>
            }
            <th class="wrap-heading time-column">Actual End</th>
            <th class="variance-column">Variance</th>
            <th class="wrap-heading">Machining Status</th>

            @if (showRescheduleColumn()) {
              <th class="reschedule-column" title="Reschedule">Resch.</th>
            }

            @if (showCompletedDayColumn()) {
              <th class="wrap-heading date-column">Job Done</th>
            }
          </tr>
        </thead>

        <tbody>
          @if (loading()) {
            <tr>
              <td [attr.colspan]="getColumnCount()" class="no-data">
                Loading...
              </td>
            </tr>
          } @else if (jobs().length === 0) {
            <tr>
              <td [attr.colspan]="getColumnCount()" class="no-data">
                No schedule
              </td>
            </tr>
          } @else {
            @for (job of jobs(); track job.operationId) {
              <tr>
                <td class="date-cell">
                  <span class="due-date-badge" [ngClass]="getDueClass(job)">
                    {{ formatScheduleDate(job.dueDate) }}
                  </span>
                </td>

                <td>{{ getJobRef(job.jobNumber) }}</td>
                <td>{{ job.partNumber }} of {{ job.jobParts }}</td>
                <td>{{ job.productName }}</td>
                <td>{{ job.quantity }}</td>
                <td>{{ job.material }}</td>

                <td>
                  <span
                    class="orientation-badge"
                    [class.orientation-portrait]="isPortrait(job)"
                    [class.orientation-landscape]="!isPortrait(job)"
                  >
                    {{ isPortrait(job) ? 'P' : 'L' }}
                  </span>
                </td>

                <td class="dimensions-column">{{ job.length }} x {{ job.width }}</td>
                <td>{{ job.thickness }}</td>
                <td class="time-cell">{{ formatSetupTime(job) }}</td>
                <td class="time-cell">{{ formatPlannedStart(job) }}</td>
                <td class="time-cell">{{ formatBreak(job) }}</td>
                <td class="time-cell">{{ formatTime(job.plannedFinish) }}</td>

                <td class="time-cell">
                  @if (job.actualStart) {
                    {{ formatTime(job.actualStart) }}
                  } @else if (showUnsignedSignoffsAsDash()) {
                    -
                  } @else {
                  <job-phase-param
                    [param]="buildSignoffParam(job.actualStartParamId)"
                    [currentValue]="''"
                    [disabled]="isActualStartDisabled(job)"
                    [valueState]="getActualStartValueState(job)"
                    (signoffRequested)="onSignOff(job, job.stepNumber === 1, $event)"
                  />
                  }
                </td>

                @if (showFirstOffColumn()) {
                    <td class="time-cell">
                     @if (job.firstOffAt) {
                      {{ formatTime(job.firstOffAt) }}
                    } @else {
                    @if (job.firstOffParamId != null) {
                        @if (showUnsignedSignoffsAsDash()) {
                          -
                        } @else {
                          <job-phase-param
                            [param]="buildSignoffParam(job.firstOffParamId)"
                            [currentValue]="''"
                            [disabled]="getDisabledStatus(job.status, JobStatus.STARTED)"
                            [valueState]="getScheduleSignoffValueState(job.status, JobStatus.STARTED)"
                            (signoffRequested)="onSignOff(job, false, $event)"
                          />
                        }
                        }
                    }
                    </td>
                }

                @if (showRpiColumn()) {
                  <td class="rpi-column">
                    <button
                      type="button"
                      class="rpi-cell-button"
                      (click)="openRpiForm(job)"
                      [disabled]="getDisabledStatus(job.status, JobStatus.STARTED)"
                    >
                      +
                    </button>
                  </td>
                }

                <td class="time-cell">
                  @if (job.actualFinish) {
                    {{ formatTime(job.actualFinish) }}
                  } @else if (showUnsignedSignoffsAsDash()) {
                    -
                  } @else {
                    <job-phase-param
                      [param]="buildSignoffParam(job.actualFinishParamId)"
                      [currentValue]="''"
                      [disabled]="isActualEndDisabled(job)"
                      [valueState]="getActualEndValueState(job)"
                      (signoffRequested)="onSignOff(job, false, $event)"
                    />                  }
                </td>

                <td class="variance-column">
                  @if (hasVariance(job)) {
                    <span
                      class="variance-badge"
                      [class.variance-positive]="isVariancePositive(job)"
                      [class.variance-negative]="isVarianceNegative(job)"
                    >
                      {{ formatVariance(job) }}
                    </span>
                  }
                </td>

                <td>{{ getStatus(job.status) }}</td>

                @if (showRescheduleColumn()) {
                  <td class="reschedule-column">
                    <button
                      type="button"
                      class="reschedule-button icon-button"
                      [disabled]="unlockingReschedule() || !canRequestReschedule(job)"
                      (click)="unlockReschedule(job)"
                      title="Reschedule"
                      aria-label="Reschedule"
                    >
                      <mat-icon aria-hidden="true">{{ unlockingReschedule() ? 'hourglass_empty' : 'event_repeat' }}</mat-icon>
                      <span class="sr-only">{{ unlockingReschedule() ? 'Unlocking reschedule' : 'Reschedule' }}</span>
                    </button>
                  </td>
                }

                @if (showCompletedDayColumn()) {
                  <td class="date-cell">{{ formatCompletedDate(job.completedAt) }}</td>
                }
              </tr>
            }
          }
        </tbody>
      </table>

      @if (rpiDialogJob(); as rpiJob) {
        <div class="modal-backdrop" (click)="closeRpiForm()">
          <div class="modal-panel" (click)="$event.stopPropagation()">
            <label class="modal-field">
              RPI
              <input
                type="text"
                autocomplete="off"
                autocorrect="off"
                autocapitalize="off"
                spellcheck="false"
                class="rpi-input"
                [ngModel]="rpiNumber()"
                (ngModelChange)="onRpiChange($event)"
              />
            </label>

            <div class="modal-actions">
              <button type="button" (click)="closeRpiForm()">Cancel</button>
              <button
                type="button"
                [disabled]="!rpiNumber().trim()"
                (click)="saveRpiForm(rpiJob)"
              >
                Save
              </button>
            </div>
          </div>
        </div>
      }
    </div>
  `,
  styleUrl: './schedule-list.component.css'
})
export class ScheduleListComponent implements OnInit, OnChanges {
  JobStatus = JobStatus;

  machineId = input<number | null>(null);
  date = input<string | null>(null);
  machineName = input<string | null>(null);
  showActionColumns = input(true);
  compareDueDateToCompletion = input(false);
  showUnsignedSignoffsAsDash = input(false);

  private deviceService = inject(DeviceService);
  private jobService = inject(JobService);
  private configService = inject(ConfigService);
  private authService = inject(AuthService);
  private realtimeEvents = inject(RealtimeEventsService);
  private destroyRef = inject(DestroyRef);
  private router = inject(Router);

  machines = signal<MachineInput[]>([]);
  jobs = signal<ScheduledJobPartView[]>([]);

  selectedMachineId = signal<number | null>(null);
  selectedDate = signal<Moment | null>(null);

  loading = signal(false);
  error = signal('');
  unlockingReschedule = signal(false);
  rescheduleError = signal<string | null>(null);
  private reloadTimer: ReturnType<typeof setTimeout> | null = null;
  private varianceTimer: ReturnType<typeof setInterval> | null = null;
  private now = signal(moment());

  rpiDialogJob = signal<ScheduledJobPartView | null>(null);
  rpiNumber = signal('');

  buildSignoffParam(partParamId: number): JobPartParam {
    return {
      partParamId,
      partPhaseId: 0,
      phaseId: 0,
      phaseNumber: 0,
      input: 3,
      name: 'sign',
      value: null,
      valuedAt: null,
      config: 'SIGN(' + this.deviceService.getStatus().users[0].roles[0] + ')',
      status: ParamStatus.INITIALISED,
      pack: null,
      machineId: null,
      order: 0
    };
  }

  showRpiColumn(): boolean {
    return this.showActionColumns() && this.jobs().some(job => job.stepNumber === 1);
  }

  showFirstOffColumn(): boolean {
    return this.jobs().some(job => job.firstOffParamId != null);
  }

  showRescheduleColumn(): boolean {
    return this.showActionColumns();
  }

  showCompletedDayColumn(): boolean {
    return this.compareDueDateToCompletion();
  }

  getColumnCount(): number {
    return 17
      + (this.showFirstOffColumn() ? 1 : 0)
      + (this.showRpiColumn() ? 1 : 0)
      + (this.showRescheduleColumn() ? 1 : 0)
      + (this.showCompletedDayColumn() ? 1 : 0);
  }

  onRpiChange(value: string): void {
    this.rpiNumber.set(value);
  }

  openRpiForm(job: ScheduledJobPartView): void {
    this.error.set('');
    this.rpiNumber.set('');
    this.rpiDialogJob.set(job);
  }

  closeRpiForm(): void {
    this.rpiNumber.set('');
    this.rpiDialogJob.set(null);
  }

  async saveRpiForm(job: ScheduledJobPartView): Promise<void> {
    const rpi = this.rpiNumber();

    if (!rpi.trim()) {
      this.error.set('RPI is required.');
      return;
    }

    try {
      await this.jobService.createRpi(job.jobId, job.jobPartId, rpi.trim());
      this.closeRpiForm();
      await this.loadSchedule();
    } catch (err) {
      console.error(err);
      this.error.set(
        err instanceof Error ? err.message : 'Failed to create RPI.'
      );
    }
  }

  async onSignOff(
    job: ScheduledJobPartView,
    rpi: boolean,
    event: { param: JobPartParam; username?: string; role?: string }
  ): Promise<void> {
    try {
      await this.authService.open({
        username: event.username,
        role: event.role,
        rpi: rpi,
        firstOffQc: this.isFirstOffQcSignoff(job, event.param),
        firstOffQcDetails: this.isFirstOffQcSignoff(job, event.param)
          ? this.getFirstOffQcDetails(job)
          : undefined,
        submit: async loginResult => {
          await this.jobService.signOff(loginResult, {
            [event.param.partParamId]: {
              value: loginResult.username, paramStatus: ParamStatus.MATCHING
            }
          }, job.operationId);

          await this.loadSchedule();
        }
      });
    } catch (err) {
      console.error(err);
      this.error.set(
        err instanceof Error ? err.message : 'Failed to sign off.'
      );
    }
  }

  private isFirstOffQcSignoff(job: ScheduledJobPartView, param: JobPartParam): boolean {
    return job.firstOffQc && job.firstOffParamId === param.partParamId;
  }

  private getFirstOffQcDetails(job: ScheduledJobPartView) {
    return {
      material: job.material,
      dimensions: `${job.length} x ${job.width}`,
      thickness: job.thickness.toString()
    };
  }

  canRequestReschedule(job: ScheduledJobPartView): boolean {
    return this.hasMachineIdInput()
      && !job.actualStart
      && this.getRescheduleDate(job) != null;
  }

  async unlockReschedule(job: ScheduledJobPartView): Promise<void> {
    const scheduleDate = this.getRescheduleDate(job);

    if (!scheduleDate || !this.canRequestReschedule(job) || this.unlockingReschedule()) {
      return;
    }

    this.unlockingReschedule.set(true);
    this.rescheduleError.set(null);

    try {
      const result = await this.authService.open({
        forcePassword: true,
        delayReason: true,
        submit: async loginResult => {
          if (!loginResult.delayReason?.trim()) {
            throw new Error('Delay reason is required.');
          }

          await this.jobService.unlockScheduleReschedule(
            loginResult.username,
            loginResult.credential,
            loginResult.role
          );
        }
      });

      if (!result) {
        return;
      }

      await this.router.navigate(['/schedule/reschedule', scheduleDate], {
        queryParams: { reschedule: '1' },
        state: {
          delayReason: result.delayReason,
          delayUser: result.username,
          selectedOperationId: job.operationId,
          returnUrl: this.router.url
        }
      });
    } catch (error) {
      console.error('Failed to unlock reschedule', error);
      this.rescheduleError.set(
        this.getErrorMessage(error, 'Failed to unlock rescheduling.')
      );
    } finally {
      this.unlockingReschedule.set(false);
    }
  }

  async ngOnInit(): Promise<void> {
    const unsubscribe = this.realtimeEvents.subscribeSchedule(event => {
      if (this.isRelevantScheduleEvent(event)) {
        this.debounceLoadSchedule();
      }
    });

    this.destroyRef.onDestroy(() => {
      unsubscribe();
      this.clearReloadTimer();
      this.clearVarianceTimer();
    });

    this.startVarianceTimer();
    this.syncDateInput();

    if (this.hasMachineIdInput()) {
      await this.loadSchedule();
      return;
    }

    await this.loadMachines();
  }

  async ngOnChanges(changes: SimpleChanges): Promise<void> {
    if ('date' in changes && !changes['date'].firstChange) {
      this.syncDateInput();
    }

    if (
      ('machineId' in changes && !changes['machineId'].firstChange)
      || ('date' in changes && !changes['date'].firstChange)
    ) {
      if (this.hasMachineIdInput()) {
        await this.loadSchedule();
      }
    }
  }

  hasMachineIdInput(): boolean {
    return this.machineId() != null;
  }

  async loadMachines(): Promise<void> {
    try {
      const machines = await this.configService.getMachineList();

      const sorted = machines.sort((a, b) =>
        a.name.localeCompare(b.name, 'en-GB', { sensitivity: 'base' })
      );

      this.machines.set(sorted);
    } catch (err) {
      console.error(err);
      this.error.set('Failed to load machines.');
    }
  }

  onMachineChange(machineId: number | null): void {
    this.selectedMachineId.set(machineId);
    void this.loadSchedule();
  }

  onDateChange(date: Moment | null): void {
    this.selectedDate.set(date);
    void this.loadSchedule();
  }

  async loadSchedule(): Promise<void> {
    this.error.set('');

    const machineId = this.machineId() ?? this.selectedMachineId();

    if (machineId == null) {
      this.jobs.set([]);
      this.loading.set(false);
      return;
    }

    this.loading.set(true);

    try {
      const jobs = await this.jobService.getJobsForMachine(machineId, this.buildDateStringOrNull());

      this.jobs.set(jobs);
    } catch (err) {
      console.error(err);
      this.error.set('Failed to load schedule.');
      this.jobs.set([]);
    } finally {
      this.loading.set(false);
    }
  }

  private debounceLoadSchedule(): void {
    this.clearReloadTimer();
    this.reloadTimer = setTimeout(() => {
      void this.loadSchedule();
    }, 500);
  }

  private clearReloadTimer(): void {
    if (this.reloadTimer == null) {
      return;
    }

    clearTimeout(this.reloadTimer);
    this.reloadTimer = null;
  }

  private startVarianceTimer(): void {
    this.clearVarianceTimer();
    this.varianceTimer = setInterval(() => {
      this.now.set(moment());
    }, 60_000);
  }

  private clearVarianceTimer(): void {
    if (this.varianceTimer == null) {
      return;
    }

    clearInterval(this.varianceTimer);
    this.varianceTimer = null;
  }

  private isRelevantScheduleEvent(event: ScheduleChangedEvent): boolean {
    const machineId = this.machineId() ?? this.selectedMachineId();

    if (machineId == null) {
      return false;
    }

    const machineIds = event.machineIds ?? [];
    if (machineIds.length > 0 && !machineIds.includes(machineId)) {
      return false;
    }

    const date = this.buildDateStringOrNull();
    return !date || !event.scheduledDate || event.scheduledDate === date;
  }

  private buildDateStringOrNull(): string | null {
    const date = this.selectedDate();
    return date == null ? null : date.format(UK_DATE_FORMATS.storage);
  }

  private getRescheduleDate(job: ScheduledJobPartView): string | null {
    const selectedDate = this.buildDateStringOrNull();

    if (selectedDate) {
      return selectedDate;
    }

    if (!job.plannedStart) {
      return null;
    }

    const parsed = moment.parseZone(job.plannedStart);
    return parsed.isValid() ? parsed.format(UK_DATE_FORMATS.storage) : null;
  }

  private getErrorMessage(error: unknown, fallback: string): string {
    const err = error as {
      error?: { message?: string };
      message?: string;
    };

    return err?.error?.message || err?.message || fallback;
  }

  private syncDateInput(): void {
    const date = this.date();
    if (!date) {
      this.selectedDate.set(null);
      return;
    }

    const parsed = moment(date, UK_DATE_FORMATS.storage, true);
    this.selectedDate.set(parsed.isValid() ? parsed : null);
  }

  formatUkDate(value: string | null): string {
    if (!value) return '';
    const parsed = moment.parseZone(value);
    return parsed.isValid() ? parsed.format('DD/MM/YYYY') : value;
  }

  formatScheduleDate(value: string | null): string {
    if (!value) return '';
    const parsed = moment.parseZone(value);
    return parsed.isValid() ? parsed.format('DD/MM') : value;
  }

  formatCompletedDate(value: string | null): string {
    if (!value) return '-';

    const parsed = moment.parseZone(value);
    return parsed.isValid() ? parsed.format('DD/MM') : value;
  }

  formatTime(value: string | null): string {
    if (!value) return '';
    const parsed = moment.parseZone(value);
    return parsed.isValid() ? parsed.format('HH:mm') : '';
  }

  getDueClass(job: ScheduledJobPartView): string {
    if (this.compareDueDateToCompletion()) {
      return this.getCompletionDueClass(job);
    }

    const value = job.dueDate;
    if (!value) return '';

    const date = moment.parseZone(value).startOf('day');
    const today = moment().startOf('day');

    if (date.isBefore(today)) return 'due-past';
    if (date.isSame(today)) return 'due-today';
    return 'due-future';
  }

  private getCompletionDueClass(job: ScheduledJobPartView): string {
    const dueDate = moment.parseZone(job.dueDate).startOf('day');
    if (!dueDate.isValid()) return '';

    const completionDate = (job.completedAt ? moment.parseZone(job.completedAt) : moment()).startOf('day');
    if (!completionDate.isValid()) return '';

    if (completionDate.isAfter(dueDate)) return 'due-past';
    if (completionDate.isSame(dueDate)) return 'due-today';
    return 'due-future';
  }

  isPortrait(job: ScheduledJobPartView): boolean {
    return job.length > job.width;
  }

  hasVariance(job: ScheduledJobPartView): boolean {
    if (this.isInSetupVariance(job)) {
      return true;
    }

    return this.getVarianceMinutes(job) != null;
  }

  getVarianceMinutes(job: ScheduledJobPartView): number | null {
    if (!job.plannedFinish) return null;

    const planned = moment.parseZone(job.plannedFinish);
    if (!planned.isValid()) return null;

    if (!job.actualFinish) {
      return planned.diff(this.now(), 'minutes');
    }

    const actual = moment.parseZone(job.actualFinish);
    if (!actual.isValid()) return null;

    return planned.diff(actual, 'minutes');
  }

  formatVariance(job: ScheduledJobPartView): string {
    if (this.isInSetupVariance(job)) {
      return 'Setup';
    }

    const mins = this.getVarianceMinutes(job);
    if (mins == null) return '';

    if (
      job.status !== JobStatus.AWAITING
      && job.status !== JobStatus.READY
      && !job.actualFinish
    ) {
      return mins >= 0 ? 'On time' : 'Delayed';
    }

    const sign = mins >= 0 ? '+' : '-';
    const abs = Math.abs(mins);

    const h = Math.floor(abs / 60);
    const m = abs % 60;

    return `${sign}${h.toString().padStart(2, '0')}:${m
      .toString()
      .padStart(2, '0')}`;
  }

  isVariancePositive(job: ScheduledJobPartView): boolean {
    if (this.isInSetupVariance(job)) {
      const plannedStart = this.getPlannedProductionStart(job);
      return plannedStart == null || plannedStart.diff(this.now(), 'minutes') >= 0;
    }

    const mins = this.getVarianceMinutes(job);
    return mins != null && mins >= 0;
  }

  isVarianceNegative(job: ScheduledJobPartView): boolean {
    if (this.isInSetupVariance(job)) {
      const plannedStart = this.getPlannedProductionStart(job);
      return plannedStart != null && plannedStart.diff(this.now(), 'minutes') < 0;
    }

    const mins = this.getVarianceMinutes(job);
    return mins != null && mins < 0;
  }

  private isInSetupVariance(job: ScheduledJobPartView): boolean {
    return !job.actualStart && (job.setupMinutes ?? 0) > 0;
  }

  private getPlannedProductionStart(job: ScheduledJobPartView): Moment | null {
    if (!job.plannedStart) return null;

    const plannedStart = moment.parseZone(job.plannedStart);
    if (!plannedStart.isValid()) return null;

    return plannedStart.add(job.setupMinutes ?? 0, 'minutes');
  }

  getStatus(status: JobStatus): string {
    return JobStatusLabel[status];
  }

  getJobRef(jobNumber: number): string {
    return this.jobService.getJobRef(jobNumber);
  }

  formatBreak(job: ScheduledJobPartView): string {
    const mins = job.breakMinutes;
    if (mins == null) return '';

    const abs = Math.abs(mins);
    const h = Math.floor(abs / 60);
    const m = abs % 60;

    return `${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}`;
  }

  formatSetupTime(job: ScheduledJobPartView): string {
    return this.formatPlannedTime(job, 0);
  }

  formatPlannedStart(job: ScheduledJobPartView): string {
    return this.formatPlannedTime(job, job.setupMinutes ?? 0);
  }

  private formatPlannedTime(job: ScheduledJobPartView, offsetMinutes: number): string {
    const value = job.plannedStart;
    if (!value) return '';

    const planned = moment.parseZone(value);
    if (!planned.isValid()) return '';

    const displayTime = planned.clone().add(offsetMinutes, 'minutes');
    const selected = this.selectedDate();
    if (!selected) {
      return displayTime.format('HH:mm');
    }

    const selectedStart = selected.clone().startOf('day');
    const plannedStart = displayTime.clone().startOf('day');

    const dayDiff = plannedStart.diff(selectedStart, 'days');
    const time = displayTime.format('HH:mm');

    if (dayDiff < 0) {
      return `${time} (${dayDiff} Day${Math.abs(dayDiff) > 1 ? 's' : ''})`;
    }

    return time;
  }

  getDisabledStatus(status: JobStatus, enabledStatus: JobStatus): boolean {
    return this.loading() || status !== enabledStatus;
  }

  getScheduleSignoffValueState(
    status: JobStatus,
    enabledStatus: JobStatus
  ): 'disabled' | 'required' | 'complete' | 'neutral' {
    if (this.getDisabledStatus(status, enabledStatus)) {
      return 'disabled';
    }

    return 'required';
  }

  isActualStartDisabled(job: ScheduledJobPartView): boolean {
    if (this.loading() || job.status !== JobStatus.READY || job.actualStart) {
      return true;
    }

    const machineJobs = this.jobs().filter(candidate => candidate.machineId === job.machineId);
    const machineHasStartedJob = machineJobs.some(candidate =>
      candidate.status === JobStatus.STARTED && !candidate.actualFinish
    );

    if (machineHasStartedJob) {
      return true;
    }

    const nextReadyJob = machineJobs.find(candidate =>
      candidate.status === JobStatus.READY && !candidate.actualStart
    );

    return nextReadyJob?.operationId !== job.operationId;
  }

  getActualStartValueState(job: ScheduledJobPartView): 'disabled' | 'required' | 'complete' | 'neutral' {
    return this.isActualStartDisabled(job) ? 'disabled' : 'required';
  }

  isActualEndDisabled(job: ScheduledJobPartView): boolean {
    if (this.getDisabledStatus(job.status, JobStatus.STARTED)) {
      return true;
    }

    return job.firstOffParamId != null && !job.firstOffAt;
  }

  getActualEndValueState(job: ScheduledJobPartView): 'disabled' | 'required' | 'complete' | 'neutral' {
    return this.isActualEndDisabled(job) ? 'disabled' : 'required';
  }
}
