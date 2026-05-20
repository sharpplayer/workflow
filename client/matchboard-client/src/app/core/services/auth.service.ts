import { ApplicationRef, ComponentRef, computed, createComponent, EnvironmentInjector, inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom, Subject } from 'rxjs';
import { API_BASE_URL } from '../../app.config';
import { DeviceService, DeviceStatus } from './device.service';
import { Router } from '@angular/router';
import { LoggedOnOperator } from '../../features/job/job-phase-param/job-phase-param.component';
import {
  LoginComponent,
  LoginQcDetails,
  LoginResult
} from '../../features/login/login/login.component';
import { LoginResetComponent } from '../../features/login/reset/reset.component';

export interface ResetResult {
  username: string;
  credential: string;
  pin: boolean;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private http = inject(HttpClient);
  private deviceService = inject(DeviceService);
  private router = inject(Router);

  readonly loggedOnOperators = computed<LoggedOnOperator[]>(() => {
    const status = this.deviceService.status();
    const users = status?.users ?? [];

    return users
      .flatMap(user => (user.roles ?? []).map(role => ({
        username: user.user?.trim() ?? '',
        role: role?.trim() ?? ''
      })))
      .filter(user => !!user.username && !!user.role);
  });

  async registerSession(
    username: string,
    password: string,
    role: string
  ): Promise<DeviceStatus> {
    try {
      const status = await firstValueFrom(
        this.http.post<DeviceStatus>(
          `${API_BASE_URL}/api/session`,
          { username, password, role },
          { withCredentials: true }
        )
      );

      this.deviceService.setStatus(status);
      return status;
    } catch (err) {
      throw new Error(this.getErrorMessage(err, 'Login failed.'));
    }
  }

  async resetPassword(reset: ResetResult): Promise<DeviceStatus> {
    const status = await firstValueFrom(
      this.http.patch<DeviceStatus>(
        `${API_BASE_URL}/api/session`,
        {
          username: reset.username,
          password: reset.credential,
          pin: reset.pin
        },
        { withCredentials: true }
      )
    );

    this.deviceService.setStatus(status);
    return status;
  }

  private getErrorMessage(err: unknown, fallback: string): string {
    if (err instanceof HttpErrorResponse) {
      return err.error?.message || err.message || fallback;
    }

    if (err instanceof Error) {
      return err.message;
    }

    return fallback;
  }

  redirectAfterLogin(status: DeviceStatus, username: string = '', returnUrl: string | null = null) {
    if (status.passwordReset) {
      return this.router.navigate(['/reset-password'], {
        queryParams: { username }
      });
    }

    if (status.users.length === 0) {
      return this.router.navigate(['/login']);
    }

    const adminUser = status.users.find(user => user.roles.includes('ADMIN'));
    const user = adminUser ?? status.users[0];
    const roles = user.roles ?? [];
    const role = roles[0] ?? '';
    const workstation = user.workstation;

    if (adminUser) {
      if (returnUrl?.startsWith('/admin')) {
        return this.router.navigateByUrl(returnUrl);
      }

      return this.router.navigate(['/admin'], {
        state: { username, role }
      });
    }

    if (workstation !== 0) {
      return this.router.navigate(['/schedule', workstation], {
        state: { username, role, workstation }
      });
    }

    return this.router.navigate(['/job'], {
      state: { username, role: roles.join(',') }
    });
  }

  async logout(username: string) {
    try {
      const newStatus = await firstValueFrom(
        this.http.delete<DeviceStatus>(
          `${API_BASE_URL}/api/session/${username}`,
          { withCredentials: true }
        )
      );

      this.deviceService.setStatus(newStatus);
      this.router.navigate(['/login']);
    } catch (err) {
      console.error('Logout failed', err);
    }
  }

  async logoutAll() {
    try {
      const newStatus = await firstValueFrom(
        this.http.delete<DeviceStatus>(
          `${API_BASE_URL}/api/session`,
          { withCredentials: true }
        )
      );

      this.deviceService.setStatus(newStatus);
      this.router.navigate(['/login']);
    } catch (err) {
      console.error('Logout failed', err);
    }
  }

  private readonly environmentInjector = inject(EnvironmentInjector);
  private readonly appRef = inject(ApplicationRef);

  async open(params: {
    username?: string;
    role?: string;
    rpi?: boolean;
    forcePassword?: boolean;
    delayReason?: boolean;
    firstOffQc?: boolean;
    firstOffQcDetails?: LoginQcDetails;
    submit?: (loginResult: LoginResult) => Promise<void>;
  }): Promise<LoginResult | null> {
    const result$ = new Subject<LoginResult | null>();

    const container = document.createElement('div');
    container.style.cssText = `
      position: fixed !important;
      top: 0 !important;
      left: 0 !important;
      width: 100vw !important;
      height: 100vh !important;
      display: flex !important;
      align-items: center !important;
      justify-content: center !important;
      z-index: 9999 !important;
      background: rgba(0,0,0,0.55) !important;
      margin: 0 !important;
      padding: 0 !important;
    `;
    document.body.appendChild(container);

    let currentRef: ComponentRef<LoginComponent | LoginResetComponent> | null = null;

    const destroyCurrent = (): void => {
      if (currentRef) {
        this.appRef.detachView(currentRef.hostView);
        currentRef.destroy();
        currentRef = null;
      }
    };

    const cleanup = (): void => {
      destroyCurrent();
      container.remove();
      result$.complete();
    };

    const mount = (ref: ComponentRef<LoginComponent | LoginResetComponent>): void => {
      this.appRef.attachView(ref.hostView);
      const domElem = ref.location.nativeElement as HTMLElement;
      container.appendChild(domElem);
      currentRef = ref;
    };

    const showReset = (
      userNameValue: string,
      mode: 'password' | 'pin' = 'password',
      resultAfterReset: LoginResult | null = null
    ): void => {
      destroyCurrent();

      const ref = createComponent(LoginResetComponent, {
        environmentInjector: this.environmentInjector
      });

      ref.setInput('username', userNameValue);

      if (mode === 'pin') {
        ref.setInput('mode', 'pin');
      }

      ref.instance.passwordReset.subscribe(async (resetResult: ResetResult) => {
        try {
          await this.resetPassword(resetResult);
          result$.next(resultAfterReset);
          cleanup();
        } catch (err) {
          ref.instance.errorMsg.set(this.getErrorMessage(err, 'Reset failed.'));
        }
      });

      mount(ref);
    };

    const showLogin = (): void => {
      destroyCurrent();

      const ref = createComponent(LoginComponent, {
        environmentInjector: this.environmentInjector
      });

      const username = params.username ?? '';
      const role = params.role ?? '';
      const mode: 'pin' | 'password' =
        !params.forcePassword && username && this.deviceService.isUserLoggedIn(username)
          ? 'pin'
          : 'password';
      ref.setInput('username', username);
      ref.setInput('role', role);
      ref.setInput('mode', mode);
      ref.setInput('showCancel', true);
      ref.setInput('rpi', params.rpi ?? false)
      ref.setInput('delayReason', params.delayReason ?? false);
      ref.setInput('firstOffQc', params.firstOffQc ?? false);
      ref.setInput('firstOffQcDetails', params.firstOffQcDetails ?? null);

      ref.instance.loginSubmit.subscribe(async (loginResult: LoginResult) => {
        if (params.submit) {
          try {
            await params.submit(loginResult);

            if (loginResult.passwordReset) {
              showReset(loginResult.username, 'password', loginResult);
            } else if (loginResult.pinReset) {
              showReset(loginResult.username, 'pin', loginResult);
            } else {
              result$.next(loginResult);
              cleanup();
            }
          } catch (err) {
            ref.setInput('authError', this.getErrorMessage(err, 'Signoff failed.'));
          }

          return;
        }

        if (loginResult.passwordReset) {
          showReset(loginResult.username, 'password');
        } else if (loginResult.pinReset) {
          showReset(loginResult.username, 'pin');
        } else {
          result$.next(loginResult);
          cleanup();
        }
      });

      ref.instance.cancelled.subscribe(() => {
        result$.next(null);
        cleanup();
      });

      mount(ref);
    };

    showLogin();

    return firstValueFrom(result$);
  }
}
