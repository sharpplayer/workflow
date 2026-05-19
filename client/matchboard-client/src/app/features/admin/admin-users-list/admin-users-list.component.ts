import { Component, computed, effect, inject, output, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { User, UserService } from '../../../core/services/user.service';

@Component({
  selector: 'admin-users-list',
  standalone: true,
  imports: [CommonModule],
  template: `
    <div class="list-container">
      @if (loading()) {
        <div>Loading users...</div>
      } @else if (error()) {
        <div>{{ error() }}</div>
      } @else if (users().length > 0) {
        <table>
          <thead>
            <tr>
              <th>Username</th>
              <th>Roles</th>
              <th>Enabled</th>
            </tr>
          </thead>
          <tbody>
            @for (user of pagedUsers(); track user.username) {
              <tr (click)="edit.emit(user)">
                <td>{{ user.username }}</td>
                <td>{{ user.roles.join(', ') }}</td>
                <td [class.status-yes]="user.enabled"
                    [class.status-no]="!user.enabled">{{ user.enabled ? 'Yes' : 'No' }}</td>
              </tr>
            }
          </tbody>
        </table>

        <div class="pager">
          <a
            href=""
            (click)="previousPage($event)"
            [class.disabled]="currentPage() === 1 || loading()"
            [attr.aria-disabled]="currentPage() === 1 || loading()">
            Previous
          </a>

          <span class="page-info">
            Showing {{ pageStart() }}-{{ pageEnd() }} of {{ users().length }} user{{ users().length === 1 ? '' : 's' }}
          </span>

          <a
            href=""
            (click)="nextPage($event)"
            [class.disabled]="currentPage() === totalPages() || loading()"
            [attr.aria-disabled]="currentPage() === totalPages() || loading()">
            Next
          </a>
        </div>
      } @else {
        <div>No users found.</div>
      }
    </div>
  `,
  styleUrl: './admin-users-list.component.css'
})
export class AdminUsersListComponent {
  private readonly userService = inject(UserService);

  readonly edit = output<User>();

  readonly users = this.userService.users;
  readonly loading = signal(true);
  readonly error = signal('');
  readonly pageSize = signal(50);
  readonly currentPage = signal(1);

  readonly totalPages = computed(() => Math.max(1, Math.ceil(this.users().length / this.pageSize())));
  readonly pagedUsers = computed(() => {
    const start = (this.currentPage() - 1) * this.pageSize();
    return this.users().slice(start, start + this.pageSize());
  });
  readonly pageStart = computed(() => {
    if (this.users().length === 0) {
      return 0;
    }

    return (this.currentPage() - 1) * this.pageSize() + 1;
  });
  readonly pageEnd = computed(() => Math.min(this.currentPage() * this.pageSize(), this.users().length));

  constructor() {
    effect(() => {
      if (this.currentPage() > this.totalPages()) {
        this.currentPage.set(this.totalPages());
      }
    });

    void this.loadUsers();
  }

  previousPage(event: Event): void {
    event.preventDefault();
    this.currentPage.update(page => Math.max(1, page - 1));
  }

  nextPage(event: Event): void {
    event.preventDefault();
    this.currentPage.update(page => Math.min(this.totalPages(), page + 1));
  }

  async loadUsers(): Promise<void> {
    this.loading.set(true);
    this.error.set('');

    try {
      await this.userService.loadUsers();
    } catch (err) {
      console.error(err);
      this.error.set('Failed to load users');
    } finally {
      this.loading.set(false);
    }
  }
}
