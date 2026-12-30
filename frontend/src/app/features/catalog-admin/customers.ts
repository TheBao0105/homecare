import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HomeCareApi, message } from '../../core/api';

interface Customer {
  id: string;
  fullName: string;
  email: string;
  phone: string | null;
  enabled: boolean;
}
interface CustomerPage {
  items: Customer[];
  total: number;
}

@Component({
  selector: 'hc-customers',
  imports: [FormsModule],
  templateUrl: './customers.html',
  styleUrl: './customers.css',
})
export class CustomerList {
  private readonly api = inject(HomeCareApi);
  readonly size = 10;
  readonly customers = signal<Customer[]>([]);
  readonly total = signal(0);
  readonly page = signal(0);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly confirming = signal<string | null>(null);
  query = '';
  status = '';
  private filter = '';

  constructor() {
    void this.search();
  }

  search() {
    if (this.busy()) return;
    const params = new URLSearchParams();
    if (this.query.trim()) params.set('q', this.query.trim());
    if (this.status) params.set('enabled', this.status);
    this.filter = params.toString();
    this.feedback.set('');
    return this.load(0);
  }

  async load(page: number) {
    this.busy.set(true);
    this.error.set('');
    this.confirming.set(null);
    const params = new URLSearchParams(this.filter);
    params.set('page', String(page));
    params.set('size', String(this.size));
    try {
      const result = await this.api.get<CustomerPage>('/admin/customers?' + params);
      this.customers.set(result.items);
      this.total.set(result.total);
      this.page.set(page);
    } catch (error) {
      this.customers.set([]);
      this.total.set(0);
      this.error.set(message(error, 'Không tải được danh sách khách hàng.'));
    } finally {
      this.busy.set(false);
    }
  }

  async changeStatus(customer: Customer) {
    if (this.busy() || this.confirming() !== customer.id) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    try {
      const saved = await this.api.mutate<Customer>(
        'PUT',
        '/admin/customers/' + customer.id + '/status',
        { enabled: !customer.enabled },
      );
      this.feedback.set((saved.enabled ? 'Đã mở khóa ' : 'Đã khóa ') + saved.email + '.');
      const lastOnFilteredPage =
        new URLSearchParams(this.filter).has('enabled') && this.customers().length === 1;
      await this.load(lastOnFilteredPage ? Math.max(0, this.page() - 1) : this.page());
    } catch (error) {
      this.error.set(message(error, 'Không cập nhật được trạng thái tài khoản.'));
    } finally {
      this.busy.set(false);
    }
  }
}
