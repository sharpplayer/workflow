import { inject, Injectable, signal } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { API_BASE_URL } from '../../app.config';

export interface User {
  username: string;
  roles: string[];
  enabled: boolean;
}

interface UsersResponse {
  users: User[];
}

@Injectable({ providedIn: 'root' })
export class UserService {
  private http = inject(HttpClient);

  // Signal for users
  users = signal<User[]>([]);

  // Load all users from API
  async loadUsers(): Promise<void> {
    const res = await firstValueFrom(
      this.http.get<UsersResponse>(`${API_BASE_URL}/api/users`, { withCredentials: true })
    );
    this.users.set(res.users);
  }

  // Create user and refresh users
  async createUser(user: Partial<User>): Promise<void> {
    try {
      await firstValueFrom(
        this.http.post(`${API_BASE_URL}/api/users`, user, { withCredentials: true })
      );
      await this.loadUsers();
    } catch (err) {
      throw new Error(this.getErrorMessage(err, 'Failed to create user.'));
    }
  }

  async updateUser(user: Partial<User>): Promise<void> {
    try {
      await firstValueFrom(
        this.http.patch(`${API_BASE_URL}/api/users`, user, { withCredentials: true })
      );
      await this.loadUsers();
    } catch (err) {
      throw new Error(this.getErrorMessage(err, 'Failed to update user.'));
    }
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
}
