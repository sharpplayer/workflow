import { CommonModule, DatePipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { ConfigService, MachineInput, RawConfig } from '../../../core/services/config.service';

interface BuildInfo {
  builtAt: string;
  builtAtEpochMs: number;
}

type ConfigTab = 'list' | 'machine' | 'about';
type ConfigMode = 'list' | 'new' | 'edit';
type ConfigType = 'int' | 'string' | 'string[]' | 'colour[]';
type MachineFormField = keyof Omit<MachineInput, 'id'>;
type MachineNumericField = Exclude<MachineFormField, 'name' | 'group'>;

interface ConfigForm {
  name: string;
  type: ConfigType;
  value: string;
}

@Component({
  selector: 'admin-config',
  standalone: true,
  imports: [CommonModule, DatePipe, FormsModule],
  template: `
    <section class="config-panel" [class.machine-panel]="activeTab() === 'machine'">
      @if (activeTab() === 'list') {
        @if (configMode() === 'list') {
          @if (configError()) {
            <p class="error">{{ configError() }}</p>
          } @else if (loadingConfig()) {
            <p class="status">Loading configuration...</p>
          } @else {
            <table>
              <thead>
                <tr>
                  <th>Key</th>
                  <th>Value</th>
                </tr>
              </thead>
              <tbody>
                @for (config of configs(); track config.name) {
                  <tr (click)="editConfig(config)">
                    <td>{{ config.name }}</td>
                    <td>{{ config.value }}</td>
                  </tr>
                }
              </tbody>
            </table>
          }
        } @else {
          <form class="config-form" (ngSubmit)="saveConfig()">
            <h2>{{ configMode() === 'new' ? 'New Config' : 'Edit Config' }}</h2>

            <label>
              Key
              <input
                type="text"
                autocomplete="off"
                autocorrect="off"
                autocapitalize="characters"
                spellcheck="false"
                [ngModel]="configForm().name"
                name="name"
                (ngModelChange)="updateConfigForm('name', $event)"
              />
            </label>

            <label>
              Type
              <select
                [ngModel]="configForm().type"
                name="type"
                [disabled]="configMode() === 'edit'"
                (ngModelChange)="updateConfigForm('type', $event)">
                @for (type of configTypes; track type) {
                  <option [value]="type">{{ type }}</option>
                }
              </select>
            </label>

            <label>
              Value
              @if (configForm().type === 'int') {
                <input
                  type="number"
                  [ngModel]="configForm().value"
                  name="value"
                  (ngModelChange)="updateConfigForm('value', $event)"
                />
              } @else if (isListType()) {
                <textarea
                  rows="4"
                  [placeholder]="configForm().type === 'colour[]' ? 'RED,BLUE,GREEN' : 'VALUE 1,VALUE 2,VALUE 3'"
                  [ngModel]="configForm().value"
                  name="value"
                  (ngModelChange)="updateConfigForm('value', $event)">
                </textarea>
              } @else {
                <input
                  type="text"
                  [ngModel]="configForm().value"
                  name="value"
                  (ngModelChange)="updateConfigForm('value', $event)"
                />
              }
            </label>

            @if (formError()) {
              <div class="form-error" role="alert">{{ formError() }}</div>
            }

            <div class="button-group">
              <button type="button" (click)="cancelConfigEdit()">Cancel</button>
              <button type="submit" [disabled]="savingConfig() || !canSaveConfig()">
                {{ savingConfig() ? 'Saving...' : 'Save' }}
              </button>
            </div>
          </form>
        }
      }

      @if (activeTab() === 'machine') {
        @if (configError()) {
          <p class="error">{{ configError() }}</p>
        } @else if (loadingConfig()) {
          <p class="status">Loading machines...</p>
        } @else {
          <table class="machine-table">
            <thead>
              <tr>
                <th>Name</th>
                <th>Group</th>
                <th>Thickness Change</th>
                <th>Edge Change</th>
                <th>Pitch Change</th>
                <th>Profile Change</th>
                <th>Major Profile Change</th>
                <th>Actions</th>
              </tr>
            </thead>
            <tbody>
              @for (machine of machines(); track machine.id) {
                <tr>
                  @if (editingMachineId() === machine.id) {
                    <td>{{ machine.name }}</td>
                    <td>
                      <input
                        class="table-input"
                        type="text"
                        autocomplete="off"
                        [ngModel]="machineForm().group"
                        (ngModelChange)="updateMachineForm('group', $event)"
                      />
                    </td>
                    <td>
                      <input
                        class="table-input number-input"
                        type="text"
                        inputmode="numeric"
                        pattern="[0-9]*"
                        [ngModel]="machineForm().thicknessSetup"
                        (ngModelChange)="updateMachineIntegerForm('thicknessSetup', $event)"
                      />
                    </td>
                    <td>
                      <input
                        class="table-input number-input"
                        type="text"
                        inputmode="numeric"
                        pattern="[0-9]*"
                        [ngModel]="machineForm().edgeSetup"
                        (ngModelChange)="updateMachineIntegerForm('edgeSetup', $event)"
                      />
                    </td>
                    <td>
                      <input
                        class="table-input number-input"
                        type="text"
                        inputmode="numeric"
                        pattern="[0-9]*"
                        [ngModel]="machineForm().pitchSetup"
                        (ngModelChange)="updateMachineIntegerForm('pitchSetup', $event)"
                      />
                    </td>
                    <td>
                      <input
                        class="table-input number-input"
                        type="text"
                        inputmode="numeric"
                        pattern="[0-9]*"
                        [ngModel]="machineForm().profileSetup"
                        (ngModelChange)="updateMachineIntegerForm('profileSetup', $event)"
                      />
                    </td>
                    <td>
                      <input
                        class="table-input number-input"
                        type="text"
                        inputmode="numeric"
                        pattern="[0-9]*"
                        [ngModel]="machineForm().majorProfileSetup"
                        (ngModelChange)="updateMachineIntegerForm('majorProfileSetup', $event)"
                      />
                    </td>
                    <td>
                      <div class="table-actions">
                        <button type="button" [disabled]="savingMachine()" (click)="cancelMachineEdit()">Cancel</button>
                        <button type="button" [disabled]="savingMachine()" (click)="saveMachine()">
                          {{ savingMachine() ? 'Saving...' : 'Save' }}
                        </button>
                      </div>
                    </td>
                  } @else {
                    <td>{{ machine.name }}</td>
                    <td>{{ machine.group }}</td>
                    <td>{{ machine.thicknessSetup }}</td>
                    <td>{{ machine.edgeSetup }}</td>
                    <td>{{ machine.pitchSetup }}</td>
                    <td>{{ machine.profileSetup }}</td>
                    <td>{{ machine.majorProfileSetup }}</td>
                    <td>
                      <button type="button" [disabled]="savingMachine()" (click)="editMachine(machine)">Edit</button>
                    </td>
                  }
                </tr>
              }
            </tbody>
          </table>
          <p class="table-note">All values are in seconds.</p>
          @if (machineFormError()) {
            <div class="form-error machine-error" role="alert">{{ machineFormError() }}</div>
          }
        }
      }

      @if (activeTab() === 'about') {
        <div class="config-grid">
          <div class="config-row">
            <div class="config-label">Frontend build time</div>
            <div class="config-value">
              @if (buildInfo(); as info) {
                {{ info.builtAt | date:'dd/MM/yyyy HH:mm:ss' }}
              } @else if (buildError()) {
                {{ buildError() }}
              } @else {
                Loading...
              }
            </div>
          </div>

          @if (buildInfo(); as info) {
            <div class="config-row">
              <div class="config-label">Build timestamp</div>
              <div class="config-value">{{ info.builtAt }}</div>
            </div>
          }

          <div class="config-row">
            <div class="config-label">Debug window</div>
            <div class="config-value">
              <label class="toggle-row">
                <input
                  type="checkbox"
                  [ngModel]="debugEnabled()"
                  (ngModelChange)="setDebugEnabled($event)"
                />
                <span>{{ debugEnabled() ? 'Enabled' : 'Disabled' }}</span>
              </label>
            </div>
          </div>
        </div>
      }
    </section>
  `,
  styles: `
    .config-panel {
      max-width: 1100px;
    }

    .machine-panel {
      width: 100%;
      max-width: none;
    }

    h2 {
      margin: 0 0 0.75rem;
      font-size: 1.25rem;
    }

    .config-grid,
    .config-form {
      max-width: 720px;
    }

    .config-row {
      display: grid;
      grid-template-columns: 220px minmax(0, 1fr);
      border: 1px solid #d9dfe7;
      border-bottom: 0;
    }

    .config-row:last-child {
      border-bottom: 1px solid #d9dfe7;
    }

    .config-label,
    .config-value {
      padding: 0.75rem 1rem;
    }

    .config-label {
      background: #000;
      color: #fff;
      font-weight: 700;
      text-transform: uppercase;
    }

    .config-value {
      background: #fff;
      color: #000;
      font-weight: 600;
      word-break: break-word;
    }

    .toggle-row {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
    }

    .toggle-row input {
      width: 1.2rem;
      height: 1.2rem;
    }

    table {
      width: 100%;
      border-collapse: collapse;
      margin-top: 1rem;
      box-shadow: 0 2px 6px rgba(0, 0, 0, 0.1);
    }

    .machine-table {
      table-layout: fixed;
    }

    thead {
      background-color: #4a90e2;
      color: white;
    }

    th,
    td {
      padding: 10px 15px;
      text-align: left;
      vertical-align: top;
    }

    tbody tr:nth-child(even) {
      background-color: #f9f9f9;
    }

    tbody tr:nth-child(odd) {
      background-color: #ffffff;
    }

    tbody tr:hover {
      background-color: #e6f2ff;
    }

    td {
      border-bottom: 1px solid #ddd;
      word-break: break-word;
    }

    .config-form {
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }

    .config-form label {
      display: flex;
      flex-direction: column;
      gap: 0.35rem;
      font-weight: 600;
    }

    .config-form input,
    .config-form select,
    .config-form textarea,
    .table-input {
      box-sizing: border-box;
      width: 100%;
      padding: 0.45rem 0.6rem;
      border: 1px solid #bfc7d1;
      border-radius: 4px;
      font: inherit;
    }

    .table-input {
      padding: 0.25rem 0.4rem;
    }

    .number-input {
      min-width: 0;
    }

    .table-actions {
      display: flex;
      gap: 0.4rem;
    }

    .table-note {
      margin: 0.5rem 0 0;
      color: #555;
      font-size: 0.9rem;
    }

    .config-form textarea {
      resize: vertical;
    }

    .button-group {
      display: flex;
      justify-content: flex-start;
      gap: 0.5rem;
    }

    button {
      padding: 4px 8px;
      border: 0;
      border-radius: 4px;
      background: #4a90e2;
      color: #fff;
      cursor: pointer;
    }

    button:hover:not(:disabled) {
      background: #357ab8;
    }

    button:disabled {
      background: #959698;
      cursor: default;
    }

    .status {
      color: #555;
    }

    .error,
    .form-error {
      color: #b00020;
    }

    .form-error {
      padding: 0.6rem 0.75rem;
      border: 1px solid #b3261e;
      border-radius: 4px;
      background: #fceeee;
    }

    .machine-error {
      margin-top: 0.75rem;
      max-width: 720px;
    }
  `
})
export class AdminConfigComponent implements OnInit {
  private readonly http = inject(HttpClient);
  private readonly configService = inject(ConfigService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly configTypes: ConfigType[] = ['int', 'string', 'string[]', 'colour[]'];

  readonly activeTab = signal<ConfigTab>('list');
  readonly configMode = signal<ConfigMode>('list');
  readonly editingOriginalName = signal<string | null>(null);
  readonly configForm = signal<ConfigForm>(this.emptyConfigForm());

  readonly buildInfo = signal<BuildInfo | null>(null);
  readonly buildError = signal<string | null>(null);
  readonly configError = signal<string | null>(null);
  readonly formError = signal<string | null>(null);
  readonly loadingConfig = signal(true);
  readonly savingConfig = signal(false);
  readonly savingMachine = signal(false);
  readonly debugEnabled = signal(localStorage.getItem('matchboardDebugEnabled') === '1');
  readonly machines = signal<MachineInput[]>([]);
  readonly configs = signal<RawConfig[]>([]);
  readonly editingMachineId = signal<number | null>(null);
  readonly machineForm = signal<MachineInput>(this.emptyMachineForm());
  readonly machineFormError = signal<string | null>(null);

  readonly canSaveConfig = computed(() => {
    const form = this.configForm();
    return form.name.trim() !== ''
      && this.configTypes.includes(form.type)
      && form.value.trim() !== '';
  });

  async ngOnInit(): Promise<void> {
    this.activeTab.set(this.toConfigTab(this.route.snapshot.data['configTab']));
    if (this.route.snapshot.data['configMode'] === 'new') {
      this.configMode.set('new');
    }

    await Promise.all([
      this.loadBuildInfo(),
      this.loadConfig()
    ]);
  }

  newConfig(): void {
    this.formError.set(null);
    this.editingOriginalName.set(null);
    this.configForm.set(this.emptyConfigForm());
    this.configMode.set('new');
  }

  editConfig(config: RawConfig): void {
    this.formError.set(null);
    this.editingOriginalName.set(config.name);
    this.configForm.set({
      name: config.name,
      type: this.toConfigType(config.type),
      value: config.value ?? ''
    });
    this.configMode.set('edit');
  }

  cancelConfigEdit(): void {
    this.formError.set(null);
    this.editingOriginalName.set(null);
    this.configForm.set(this.emptyConfigForm());
    this.configMode.set('list');
    if (this.route.snapshot.data['configMode'] === 'new') {
      void this.router.navigate(['/admin/config']);
    }
  }

  updateConfigForm(field: keyof ConfigForm, value: string): void {
    this.formError.set(null);
    this.configForm.update(form => ({
      ...form,
      [field]: field === 'type' ? this.toConfigType(value) : value
    }));
  }

  isListType(): boolean {
    return this.configForm().type === 'string[]' || this.configForm().type === 'colour[]';
  }

  async saveConfig(): Promise<void> {
    const validationError = this.validateConfigForm();
    if (validationError) {
      this.formError.set(validationError);
      return;
    }

    const form = this.configForm();
    const config: RawConfig = {
      name: form.name.trim().toUpperCase(),
      type: form.type,
      value: form.value.trim()
    };

    this.savingConfig.set(true);
    this.formError.set(null);

    try {
      if (this.configMode() === 'new') {
        await this.configService.createConfig(config);
      } else {
        await this.configService.updateConfig(this.editingOriginalName() ?? config.name, config);
      }

      await this.loadConfig();
      this.cancelConfigEdit();
      if (this.route.snapshot.data['configMode'] === 'new') {
        await this.router.navigate(['/admin/config']);
      }
    } catch (err) {
      this.formError.set(err instanceof Error ? err.message : 'Failed to save configuration.');
    } finally {
      this.savingConfig.set(false);
    }
  }

  setDebugEnabled(enabled: boolean): void {
    this.debugEnabled.set(enabled);
    window.matchboardSetDebug?.(enabled);
  }

  editMachine(machine: MachineInput): void {
    this.machineFormError.set(null);
    this.editingMachineId.set(machine.id);
    this.machineForm.set({ ...machine });
  }

  cancelMachineEdit(): void {
    this.machineFormError.set(null);
    this.editingMachineId.set(null);
    this.machineForm.set(this.emptyMachineForm());
  }

  updateMachineForm(field: MachineFormField, value: string | number): void {
    this.machineFormError.set(null);
    this.machineForm.update(form => ({
      ...form,
      [field]: field === 'name' || field === 'group' ? String(value) : Number(value)
    }));
  }

  updateMachineIntegerForm(field: MachineNumericField, value: string | number): void {
    this.machineFormError.set(null);
    const digits = String(value).replace(/\D/g, '');
    this.machineForm.update(form => ({
      ...form,
      [field]: digits === '' ? 0 : Number(digits)
    }));
  }

  async saveMachine(): Promise<void> {
    const validationError = this.validateMachineForm();
    if (validationError) {
      this.machineFormError.set(validationError);
      return;
    }

    this.savingMachine.set(true);
    this.machineFormError.set(null);

    try {
      const saved = await this.configService.updateMachine({
        ...this.machineForm(),
        name: this.machineForm().name.trim(),
        group: this.machineForm().group.trim()
      });

      this.machines.update(machines => machines.map(machine =>
        machine.id === saved.id ? saved : machine
      ));
      this.cancelMachineEdit();
    } catch (err) {
      this.machineFormError.set(err instanceof Error ? err.message : 'Failed to update machine.');
    } finally {
      this.savingMachine.set(false);
    }
  }

  private async loadBuildInfo(): Promise<void> {
    try {
      this.buildInfo.set(await firstValueFrom(
        this.http.get<BuildInfo>(`/build-info.json?t=${Date.now()}`)
      ));
    } catch (err) {
      console.error('Failed to load build info', err);
      this.buildError.set('Build time unavailable');
    }
  }

  private async loadConfig(): Promise<void> {
    this.loadingConfig.set(true);
    this.configError.set(null);

    try {
      const [machines, configs] = await Promise.all([
        this.configService.getMachineList(),
        this.configService.getConfigs()
      ]);

      this.machines.set(machines);
      this.configs.set(configs);
    } catch (err) {
      console.error('Failed to load configuration', err);
      this.configError.set('Failed to load configuration.');
    } finally {
      this.loadingConfig.set(false);
    }
  }

  private validateConfigForm(): string | null {
    const form = this.configForm();
    if (!this.canSaveConfig()) {
      return 'Key, type and value are required.';
    }

    if (form.type === 'int' && !/^-?\d+$/.test(form.value.trim())) {
      return 'Value must be an integer.';
    }

    if (form.type === 'string[]' || form.type === 'colour[]') {
      const parts = form.value.split(',').map(value => value.trim());
      if (parts.length === 0 || parts.some(value => value === '')) {
        return 'Value must be a comma delimited list with no blank items.';
      }
    }

    return null;
  }

  private emptyConfigForm(): ConfigForm {
    return {
      name: '',
      type: 'string',
      value: ''
    };
  }

  private emptyMachineForm(): MachineInput {
    return {
      id: 0,
      name: '',
      group: '',
      thicknessSetup: 0,
      edgeSetup: 0,
      pitchSetup: 0,
      profileSetup: 0,
      majorProfileSetup: 0
    };
  }

  private validateMachineForm(): string | null {
    const form = this.machineForm();
    if (form.name.trim() === '') {
      return 'Machine name is required.';
    }

    if (form.group.trim() === '') {
      return 'Machine group is required.';
    }

    const values = [
      form.thicknessSetup,
      form.edgeSetup,
      form.pitchSetup,
      form.profileSetup,
      form.majorProfileSetup
    ];

    return values.every(value => Number.isInteger(value) && value >= 0)
      ? null
      : 'Machine setup times must be whole numbers of zero or greater.';
  }

  private toConfigType(value: string): ConfigType {
    return this.configTypes.includes(value as ConfigType) ? value as ConfigType : 'string';
  }

  private toConfigTab(value: unknown): ConfigTab {
    return value === 'machine' || value === 'about' ? value : 'list';
  }
}
