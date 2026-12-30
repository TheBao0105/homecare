import { HttpClient, HttpErrorResponse, HttpParams } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';

export type Role = 'CUSTOMER' | 'TECHNICIAN' | 'ADMIN';
export interface Account {
  id: string; email: string; fullName: string; phone: string | null; role: Role;
  mustChangePassword?: boolean;
}
export interface Registration { email: string; password: string; fullName: string; phone: string; }
export interface Category { code: string; name: string; }
export interface AreaInput { name: string; active: boolean; }
export interface Area extends AreaInput { id: string; }
export interface ServiceInput {
  categoryCode: string; name: string; description: string; priceVnd: number; durationMinutes: number; active: boolean; unit?: string; revision?: number;
  requiresQuote?: boolean; repairMinutes?: number; requiresPhotos?: boolean; autoAssign?: boolean;
  warrantyDays?: number; warrantyScope?: string;
}
export interface Offering extends ServiceInput { id: string; unit: string; revision: number; }
export interface AddressInput { areaId: string; label: string; streetAddress: string; }
export interface Address extends AddressInput { id: string; areaName: string; serviceable: boolean; }

export function message(error: unknown, fallback: string): string {
  if (error instanceof HttpErrorResponse) {
    if (error.status === 0 || error.status >= 500) return 'Không kết nối được máy chủ. Vui lòng thử lại.';
    if (error.status === 401) return 'Vui lòng đăng nhập lại hoặc kiểm tra thông tin đăng nhập.';
    if (error.status === 403) return 'Bạn không có quyền thực hiện hoặc phiên làm việc đã thay đổi.';
    if (typeof error.error?.detail === 'string') return error.error.detail;
  }
  return fallback;
}

@Injectable({ providedIn: 'root' })
export class HomeCareApi {
  private readonly http = inject(HttpClient);

  get<T>(path: string) { return firstValueFrom(this.http.get<T>('/api' + path)); }

  search(category: string, query: string) {
    const params = new HttpParams().set('category', category).set('q', query);
    return firstValueFrom(this.http.get<Offering[]>('/api/services', { params }));
  }

  async mutate<T>(method: 'POST' | 'PUT' | 'DELETE' | 'PATCH', path: string, body?: unknown) {
    await this.get<void>('/auth/csrf');
    return firstValueFrom(this.http.request<T>(method, '/api' + path, { body }));
  }
}

@Injectable({ providedIn: 'root' })
export class Session {
  private readonly api = inject(HomeCareApi);
  readonly user = signal<Account | null>(null);

  async refresh() {
    try {
      const user = await this.api.get<Account>('/auth/me');
      this.user.set(user);
      return user;
    } catch (error) {
      this.user.set(null);
      if (error instanceof HttpErrorResponse && error.status === 401) return null;
      throw error;
    }
  }

  async login(email: string, password: string) {
    await this.api.mutate<void>('POST', '/auth/login', new HttpParams().set('email', email).set('password', password));
    return this.refresh();
  }

  async logout() {
    await this.api.mutate<void>('POST', '/auth/logout');
    this.user.set(null);
  }
}
