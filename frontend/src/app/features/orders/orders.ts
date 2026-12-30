import { CurrencyPipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { Order, STATUS_LABEL, needsPayment, slot } from '../../core/booking';
import { onBookingCompleted } from '../../core/booking-completions';

@Component({
  selector: 'hc-orders',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  templateUrl: './orders.html',
  styleUrl: './orders.css',
})
export class OrdersPage {
  private readonly api = inject(HomeCareApi);
  readonly statusLabel = STATUS_LABEL;
  readonly slot = slot;
  readonly orders = signal<Order[]>([]);
  readonly groups = computed(() => {
    const due = this.orders().filter(needsPayment);
    const rest = this.orders().filter(item => !needsPayment(item));
    return [
      { due: true, title: 'Cần thanh toán', items: due },
      { due: false, title: due.length ? 'Các đơn khác' : '', items: rest },
    ].filter(group => group.items.length);
  });
  readonly loading = signal(true);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly reviewing = signal<string | null>(null);
  readonly rating = signal(0);
  readonly comment = signal('');
  private version = 0;

  constructor() {
    onBookingCompleted(() => void this.load(true));
    void this.load();
  }

  async load(background = false) {
    const version = ++this.version;
    if (!background) {
      this.loading.set(true);
      this.error.set('');
    }
    try {
      const orders = await this.api.get<Order[]>('/account/orders');
      if (version === this.version) this.orders.set(orders);
    } catch (e) {
      if (version === this.version) this.error.set(message(e, 'Không tải được danh sách đơn.'));
    } finally {
      if (version === this.version) this.loading.set(false);
    }
  }

  start(id: string) {
    this.reviewing.set(id);
    this.rating.set(0);
    this.comment.set('');
    this.feedback.set('');
  }

  async cancel(id: string) {
    if (this.busy() || !window.confirm('Bạn muốn hủy đơn này?')) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.mutate<void>('POST', `/account/orders/${id}/cancel`, {});
      this.feedback.set('Đã hủy đơn.');
    } catch (e) {
      this.error.set(message(e, 'Không hủy được đơn.'));
    } finally {
      this.busy.set(false);
    }
    await this.load();
  }

  async submit(id: string) {
    if (this.busy() || !this.rating()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.mutate<void>('POST', `/account/orders/${id}/review`,
        { rating: Number(this.rating()), comment: this.comment().trim() || null });
      this.reviewing.set(null);
      this.feedback.set('Cảm ơn bạn đã gửi đánh giá.');
    } catch (e) {
      this.error.set(message(e, 'Không gửi được đánh giá.'));
    } finally {
      this.busy.set(false);
    }
    await this.load();
  }
}
