import {
  AfterViewInit,
  Component,
  computed,
  ElementRef,
  effect,
  inject,
  input,
  output,
  signal,
  ViewChild,
} from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpClient } from '@angular/common/http';
import { of } from 'rxjs';
import {
  catchError,
  distinctUntilChanged,
  map,
  switchMap,
} from 'rxjs/operators';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { API_BASE_URL } from '../../../app.config';

export type LoginMode = 'pin' | 'password';
export type LoginOption = 'password' | 'pin' | 'reset' | 'pinreset';

export interface LoginOptions {
  options: LoginOption[];
  roles: string[];
  loggedInOnDevice: boolean;
}

const ALL_NON_WORKSTATION_ROLES = 'All Non Workstation Roles';

export interface LoginResult {
  username: string;
  credential: string;
  role: string;
  pin: boolean;
  pinReset: boolean;
  passwordReset: boolean;
  rpiNumber?: string;
  delayReason?: string;
  firstOffQc?: boolean;
}

export interface LoginQcDetails {
  material: string;
  dimensions: string;
  thickness: string;
}

@Component({
  selector: 'app-login',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="modal-card">
      <h2>Sign In</h2>

      <form (ngSubmit)="submit()">
        <div class="field">
          <label>Username</label>
          <input
            type="text"
            [ngModel]="displayUsername()"
            (ngModelChange)="onUsernameChange($event)"
            name="username"
            placeholder="Username"
            autocomplete="username"
            autocorrect="off"
            autocapitalize="none"
            spellcheck="false"
            (blur)="onUsernameBlur()"
            [disabled]="false"
            #usernameInput
          />
        </div>

        <div class="field">
          <label>{{ credentialLabel() }}</label>
          <input
            type="password"
            [ngModel]="credential()"
            (ngModelChange)="onCredentialChange($event)"
            name="credential"
            [placeholder]="credentialLabel()"
            [maxlength]="isPinAvailable() ? 4 : 30"
            [pattern]="isPinAvailable() ? '[0-9]*' : ''"
            [attr.inputmode]="isPinAvailable() ? 'numeric' : null"
            autocomplete="one-time-code"
            #credentialInput
          />
          <span class="hint">{{ isPinAvailable() ? '4-digit PIN' : 'Password' }}</span>
        </div>
        @if(rpi()) {
          <div class="field">
            <label>RPI</label>
            <input
              type="text"
              autocomplete="off"
              autocorrect="off"
              autocapitalize="off"
              spellcheck="false"
              name="rpi"
              class="rpi-input"
              [ngModel]="rpiNumber()"
              (ngModelChange)="onRpiNumberChange($event)"
              (blur)="onRpiNumberBlur()"
            />
          </div>
        }
        @if(delayReason()) {
          <div class="field">
            <label>Delay Reason</label>
            <textarea
              rows="3"
              autocomplete="off"
              autocorrect="off"
              autocapitalize="sentences"
              spellcheck="true"
              name="delayReason"
              [ngModel]="delayReasonText()"
              (ngModelChange)="onDelayReasonChange($event)"
              (blur)="onDelayReasonBlur()"
            ></textarea>
          </div>
        }
        @if(firstOffQc()) {
          <div class="qc-check">
            @if (firstOffQcDetails(); as details) {
              <table class="qc-detail-table">
                <tbody>
                  <tr>
                    <th>Material</th>
                    <th>Dimensions</th>
                    <th>Thickness</th>
                  </tr>
                  <tr>
                    <td>{{ details.material }}</td>
                    <td>{{ details.dimensions }}</td>
                    <td>{{ details.thickness }}</td>
                  </tr>
                </tbody>
              </table>
            }

            <label class="field checkbox-field">
              <span>QC check performed</span>
              <input
                type="checkbox"
                name="firstOffQc"
                [ngModel]="firstOffQcConfirmed()"
                (ngModelChange)="onFirstOffQcChange($event)"
              />
            </label>
          </div>
        }
        @if (roleProvided()) {
          <div class="field">
            <label>Role</label>
            <div class="role-value">{{ constrainedRole() }}</div>
          </div>
        } @else {
          <div class="field">
            <label for="role">Role</label>
            <select
              id="role"
              name="role"
              [ngModel]="selectedRole()"
              (ngModelChange)="onRoleChange($event)"
              [disabled]="availableRoles().length === 0"
            >
              @if (availableRoles().length === 0) {
                <option value="" disabled>(Unavailable)</option>
              }

              @for (role of availableRoles(); track $index) {
                <option [value]="role">{{ getRoleLabel(role) }}</option>
              }
            </select>
          </div>
        }

        <div class="error" [class.visible]="!!displayError()">
          {{ displayError() || '\u00A0' }}
        </div>

        <div class="button-group">
          @if (showCancel()) {
            <button type="button" (click)="cancel()">Cancel</button>
          }

          <button type="submit" [disabled]="!canSubmit()">
            {{ isPinAvailable() ? 'Sign' : (showCancel() ? 'Login and Sign' : 'Login') }}
          </button>
        </div>

        <div class="loading-hint" [class.visible]="loadingOptions()">
          Fetching login options…
        </div>
      </form>
    </div>
  `,
  styleUrls: ['./login.component.css'],
})
export class LoginComponent implements AfterViewInit {
  readonly username = input('');
  readonly role = input('');
  readonly mode = input<LoginMode>('password');
  readonly authError = input('');
  readonly showCancel = input.required<boolean>();
  readonly rpi = input(false);
  readonly delayReason = input(false);
  readonly firstOffQc = input(false);
  readonly firstOffQcDetails = input<LoginQcDetails | null>(null);

  readonly loginSubmit = output<LoginResult>();
  readonly cancelled = output<void>();

  private readonly http = inject(HttpClient);

  @ViewChild('usernameInput') private usernameInput?: ElementRef<HTMLInputElement>;
  @ViewChild('credentialInput') private credentialInput?: ElementRef<HTMLInputElement>;

  readonly typedUsername = signal('');
  readonly credential = signal('');
  readonly selectedRole = signal('');
  readonly loginOptions = signal<LoginOptions>({
    options: [],
    roles: [],
    loggedInOnDevice: false,
  });
  readonly loadingOptions = signal(false);
  readonly rpiNumber = signal('');
  readonly delayReasonText = signal('');
  readonly firstOffQcConfirmed = signal(false);
  readonly optionsErrorMsg = signal('');

  private normalizeUsername(value: string): string {
    return value.trim().toUpperCase();
  }

  readonly presetUsername = computed(() => this.normalizeUsername(this.username() ?? ''));
  readonly usernameProvided = computed(() => !!this.presetUsername());
  readonly displayUsername = computed(() =>
    this.typedUsername() || this.presetUsername()
  );

  readonly effectiveUsername = computed(() =>
    this.normalizeUsername(this.typedUsername() || this.presetUsername())
  );

  readonly isPin = computed(() => this.mode() === 'pin');
  readonly constrainedRole = computed(() => (this.role() ?? '').trim());
  readonly roleProvided = computed(() => !!this.constrainedRole());

  readonly availableRoles = computed(() => this.loginOptions().roles ?? []);

  readonly roleAvailableForUser = computed(() => {
    if (!this.roleProvided()) {
      return true;
    }

    const username = this.effectiveUsername();
    if (!username) {
      return true;
    }

    return this.availableRoles().includes(this.constrainedRole());
  });

  readonly isPinAvailable = computed(() =>
    this.isPin() && this.loginOptions().options.includes('pin')
  );

  readonly credentialLabel = computed(() => {
    if (this.isPin() && !this.isPinAvailable()) {
      return this.loginOptions().loggedInOnDevice
        ? 'Password (PIN not set)'
        : 'Password (new login)';
    }
    return this.isPinAvailable() ? 'PIN' : 'Password';
  });

  readonly displayError = computed(() => {
    if (this.authError()) {
      return this.authError();
    }

    if (this.optionsErrorMsg()) {
      return this.optionsErrorMsg();
    }

    if (!this.roleAvailableForUser()) {
      return `User ${this.effectiveUsername()} is not allowed to sign as ${this.constrainedRole()}.`;
    }

    return '';
  });

  readonly validRpiNumber = computed(() => {
    if (!this.rpi()) return true;

    const value = this.rpiNumber().trim();
    return value.length > 0;
  });

  readonly validDelayReason = computed(() => {
    if (!this.delayReason()) return true;

    return this.delayReasonText().trim().length > 0;
  });

  readonly canSubmit = computed(() => {
    if (!this.effectiveUsername()) return false;
    if (!this.credential().trim()) return false;
    if (this.isPinAvailable() && this.credential().length !== 4) return false;
    if (this.rpi() && !this.validRpiNumber()) return false;
    if (this.delayReason() && !this.validDelayReason()) return false;
    if (this.firstOffQc() && !this.firstOffQcConfirmed()) return false;
    if (!this.selectedRole()) return false;
    if (this.roleProvided() && !this.roleAvailableForUser()) return false;
    return true;
  });

  constructor() {
    effect(() => {
      if (this.roleProvided()) {
        this.selectedRole.set(this.constrainedRole());
      }
    });

    toObservable(this.effectiveUsername)
      .pipe(
        map(username => username.trim()),
        distinctUntilChanged(),
        switchMap(username => {
          if (!username) {
            this.loadingOptions.set(false);
            this.optionsErrorMsg.set('');
            return of<LoginOptions>({ options: [], roles: [], loggedInOnDevice: false });
          }

          this.loadingOptions.set(true);
          this.optionsErrorMsg.set('');
          return this.http
            .get<LoginOptions>(
              `${API_BASE_URL}/api/login-options?username=${encodeURIComponent(username)}`,
              { withCredentials: true }
            )
            .pipe(
              catchError(err => {
                console.error('Login options error:', err);
                this.optionsErrorMsg.set(
                  this.getErrorMessage(err, 'Could not fetch login options.')
                );
                return of<LoginOptions>({
                  options: [],
                  roles: [],
                  loggedInOnDevice: false,
                });
              })
            );
        }),
        takeUntilDestroyed()
      )
      .subscribe(options => {
        this.loginOptions.set(options);
        this.loadingOptions.set(false);

        const roles = options.roles ?? [];
        const currentRole = this.selectedRole();

        if (this.roleProvided()) {
          this.selectedRole.set(this.constrainedRole());
        } else if (roles.length === 0) {
          this.selectedRole.set('');
        } else if (!currentRole || !roles.includes(currentRole)) {
          this.selectedRole.set(this.getDefaultRole(roles));
        }

        if (!options.options.includes('pin') && this.isPin()) {
          this.credential.set('');
        }
      });
  }

  ngAfterViewInit(): void {
    queueMicrotask(() => this.focusInitialField());
  }

  private focusInitialField(): void {
    const input = this.effectiveUsername()
      ? this.credentialInput?.nativeElement
      : this.usernameInput?.nativeElement;

    input?.focus();
    input?.select();
  }

  onUsernameChange(value: string): void {
    this.optionsErrorMsg.set('');
    this.typedUsername.set(value);
  }

  onUsernameBlur(): void {
    this.typedUsername.set(this.normalizeUsername(this.typedUsername()));
  }

  onCredentialChange(value: string): void {
    this.optionsErrorMsg.set('');

    if (this.isPinAvailable()) {
      this.credential.set(value.replace(/\D/g, '').slice(0, 4));
      return;
    }

    this.credential.set(value);
  }

  onRoleChange(value: string): void {
    if (this.roleProvided()) {
      return;
    }

    this.optionsErrorMsg.set('');
    this.selectedRole.set(value);
  }

  getRoleLabel(role: string): string {
    return role === ALL_NON_WORKSTATION_ROLES ? 'All Non Workstation Roles' : role;
  }

  private getDefaultRole(roles: string[]): string {
    return roles.includes(ALL_NON_WORKSTATION_ROLES)
      ? ALL_NON_WORKSTATION_ROLES
      : roles[0];
  }

  submit(): void {
    if (!this.canSubmit()) return;

    this.optionsErrorMsg.set('');

    this.loginSubmit.emit({
      username: this.effectiveUsername(),
      credential: this.credential(),
      role: this.selectedRole(),
      pin: this.isPinAvailable(),
      pinReset: this.loginOptions().options.includes('pinreset'),
      passwordReset: this.loginOptions().options.includes('reset'),
      rpiNumber: this.rpi() ? this.rpiNumber().trim() : undefined,
      delayReason: this.delayReason() ? this.delayReasonText().trim() : undefined,
      firstOffQc: this.firstOffQc() ? this.firstOffQcConfirmed() : undefined,
    });
  }

  cancel(): void {
    this.cancelled.emit();
  }

  private getErrorMessage(err: unknown, fallback: string): string {
    const e = err as {
      error?: { message?: string };
      message?: string;
    };

    return e?.error?.message || e?.message || fallback;
  }

  onRpiNumberChange(value: string): void {
    this.optionsErrorMsg.set('');
    this.rpiNumber.set(value);
  }

  onRpiNumberBlur(): void {
    this.rpiNumber.set(this.rpiNumber().trim());
  }

  onDelayReasonChange(value: string): void {
    this.optionsErrorMsg.set('');
    this.delayReasonText.set(value);
  }

  onDelayReasonBlur(): void {
    this.delayReasonText.set(this.delayReasonText().trim());
  }

  onFirstOffQcChange(value: boolean): void {
    this.optionsErrorMsg.set('');
    this.firstOffQcConfirmed.set(value);
  }
}
