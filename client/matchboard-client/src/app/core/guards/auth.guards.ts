import { inject } from '@angular/core';
import { CanActivateFn, Router, UrlTree } from '@angular/router';
import { DeviceService } from '../services/device.service';

export const jobGuard: CanActivateFn = () => {
  const deviceService = inject(DeviceService);
  const router = inject(Router);

  const status = deviceService.getStatus();

  if (!status) {
    return router.createUrlTree(['/login']);
  }

  if (status.users.length === 0) {
    return router.createUrlTree(['/login']);
  }

  return true;
};

export const adminGuard: CanActivateFn = (_route, state) => {
  const device = inject(DeviceService);
  const router = inject(Router);

  const status = device.status();

  const hasAdminUser = status?.users.some(user => user.roles.includes('ADMIN')) ?? false;

  if (!hasAdminUser) {
    return router.createUrlTree(['/login'], {
      queryParams: { returnUrl: state.url }
    });
  }

  return true;
};
