import { Routes } from '@angular/router';
import { AdminPageComponent } from './admin-page/admin-page.component';
import { AdminUsersComponent } from './admin-users/admin-users.component';
import { AdminProductsComponent } from './admin-products/admin-products.component';
import { AdminJobsComponent } from './admin-jobs/admin-jobs.component';
import { AdminSchedulePageComponent } from './admin-schedule-page/admin-schedule-page.component';
import { adminGuard } from '../../core/guards/auth.guards';
import { unsavedChangesGuard } from './admin.guards';
import { AdminJobListComponent } from './admin-job-list/admin-job-list.component';
import { AdminJobActivityComponent } from './admin-job-activity/admin-job-activity.component';
import { AdminScheduleListComponent } from './admin-schedule-list/admin-schedule-list.component';
import { AdminScheduleDelaysComponent } from './admin-schedule-delays/admin-schedule-delays.component';
import { AdminScheduleMachineComponent } from './admin-schedule-machine/admin-schedule-machine.component';
import { AdminConfigComponent } from './admin-config/admin-config.component';
import { AdminAnalyticsComponent } from './admin-analytics/admin-analytics.component';

export const adminRoutes: Routes = [
  {
    path: 'admin',
    component: AdminPageComponent,
    canActivate: [adminGuard],
    children: [
      { path: '', redirectTo: 'jobs', pathMatch: 'full' },

      // JOBS
      {
        path: 'jobs',
        data: {
          title: 'Jobs',
          breadcrumb: 'Jobs / List',
          subnav: [
            { label: 'List', link: '/admin/jobs' },
            { label: 'Activity', link: '/admin/jobs/activity' },
            { label: 'New', link: '/admin/jobs/new' }
          ]
        },
        children: [
          {
            path: '',
            component: AdminJobListComponent
          },
          {
            path: 'activity',
            component: AdminJobActivityComponent,
            data: {
              title: 'Job Activity',
              breadcrumb: 'Jobs / Activity',
              subnav: [
                { label: 'List', link: '/admin/jobs' },
                { label: 'Activity', link: '/admin/jobs/activity' },
                { label: 'New', link: '/admin/jobs/new' }
              ]
            }
          },
          {
            path: 'new',
            component: AdminJobsComponent,
            canDeactivate: [unsavedChangesGuard],
            data: {
              title: 'New Job',
              breadcrumb: 'Jobs / New',
              subnav: [
                { label: 'List', link: '/admin/jobs' },
                { label: 'Activity', link: '/admin/jobs/activity' },
                { label: 'New', link: '/admin/jobs/new' }
              ]
            }
          },
          {
            path: ':id',
            component: AdminJobsComponent,
            canDeactivate: [unsavedChangesGuard],
            data: {
              title: 'Edit Job',
              breadcrumb: 'Jobs / Edit',
              subnav: [
                { label: 'List', link: '/admin/jobs' },
                { label: 'Activity', link: '/admin/jobs/activity' },
                { label: 'Details', link: '' }
              ]
            }
          }
        ]
      },

      // SCHEDULE
      {
        path: 'schedule',
        data: {
          title: 'Schedule',
          breadcrumb: 'Schedule / List',
          subnav: [
            { label: 'List', link: '/admin/schedule' },
            { label: 'Delays', link: '/admin/schedule/delays' },
            { label: 'New', link: '/admin/schedule/new' }
          ]
        },
        children: [
          {
            path: '',
            component: AdminScheduleListComponent
          },
          {
            path: 'new',
            component: AdminSchedulePageComponent,
            data: {
              title: 'New Schedule',
              breadcrumb: 'Schedule / New'
            }
          },
          {
            path: 'delays',
            component: AdminScheduleDelaysComponent,
            data: {
              title: 'Schedule Delays',
              breadcrumb: 'Schedule / Delays'
            }
          },
          {
            path: ':date',
            component: AdminSchedulePageComponent,
            data: {
              title: 'Schedule',
              breadcrumb: 'Schedule / View'
            }
          },
          {
            path: ':date/machine/:machineId',
            component: AdminScheduleMachineComponent,
            data: {
              title: 'Schedule',
              breadcrumb: 'Schedule / Machine'
            }
          }
        ]
      },

      // USERS
      {
        path: 'users/new',
        component: AdminUsersComponent,
        canDeactivate: [unsavedChangesGuard],
        data: {
          title: 'Users',
          breadcrumb: 'Users / New',
          subnav: [
            { label: 'List', link: '/admin/users' },
            { label: 'New', link: '/admin/users/new' }
          ]
        }
      },
      {
        path: 'users/:username',
        component: AdminUsersComponent,
        canDeactivate: [unsavedChangesGuard],
        data: {
          title: 'Users',
          breadcrumb: 'Users / Edit',
          subnav: [
            { label: 'List', link: '/admin/users' },
            { label: 'Edit', link: '' }
          ]
        }
      },
      {
        path: 'users',
        component: AdminUsersComponent,
        canDeactivate: [unsavedChangesGuard],
        data: {
          title: 'Users',
          breadcrumb: 'Users / Manage',
          subnav: [
            { label: 'List', link: '/admin/users' },
            { label: 'New', link: '/admin/users/new' }
          ]
        }
      },

      // PRODUCTS
      {
        path: 'products',
        data: {
          title: 'Products',
          breadcrumb: 'Products / List',
          subnav: [
            { label: 'List', link: '/admin/products' }
          ]
        },
        children: [
          {
            path: '',
            component: AdminProductsComponent
          }
        ]
      },

      // ANALYTICS
      {
        path: 'analytics',
        data: {
          title: 'Analytics',
          breadcrumb: 'Analytics / Production',
          subnav: [
            { label: 'Production', link: '/admin/analytics' }
          ]
        },
        children: [
          {
            path: '',
            component: AdminAnalyticsComponent
          }
        ]
      },

      // CONFIG
      {
        path: 'config',
        data: {
          title: 'Configuration',
          subnav: [
            { label: 'List', link: '/admin/config' },
            { label: 'Machine', link: '/admin/config/machine' },
            { label: 'About', link: '/admin/config/about' },
            { label: 'New', link: '/admin/config/new' }
          ]
        },
        children: [
          {
            path: '',
            component: AdminConfigComponent,
            data: {
              breadcrumb: 'Config / List',
              configTab: 'list'
            }
          },
          {
            path: 'new',
            component: AdminConfigComponent,
            data: {
              breadcrumb: 'Config / New',
              configTab: 'list',
              configMode: 'new'
            }
          },
          {
            path: 'machine',
            component: AdminConfigComponent,
            data: {
              breadcrumb: 'Config / Machine',
              configTab: 'machine'
            }
          },
          {
            path: 'about',
            component: AdminConfigComponent,
            data: {
              breadcrumb: 'Config / About',
              configTab: 'about'
            }
          }
        ]
      }
    ]
  }
];
