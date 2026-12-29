import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { Order, PAYMENT_LABEL, STATUS_LABEL, slot } from '../../core/booking';

@Component({
  selector: 'hc-orders',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  template: `
    <div class="section-heading">
      <h1>Đơn của tôi</h1>
      <a class="text-link" routerLink="/dich-vu">Đặt thêm dịch vụ →</a>
    </div>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @if (feedback()) { <p class="notice success" role="status">{{ feedback() }}</p> }
    @if (loading()) { <p class="notice" role="status">Đang tải đơn…</p> }
    <section class="panel">
      <ul class="items">
        @for (order of orders(); track order.id) {
          <li>
            <div>
              <strong>{{ order.serviceName }}</strong>
              <p>{{ slot(order) }} · {{ order.addressText }}, {{ order.areaName }}</p>
              <p>
                @if (order.technicianName) { Kỹ thuật viên: {{ order.technicianName }} }
                @else if (order.status === 'PENDING') { Đang chờ HomeCare phân công kỹ thuật viên }
              </p>
              <small>{{ statusLabel[order.status] }}</small>
              <small [class.active]="order.paymentStatus === 'PAID'">
                {{ paymentLabel[order.paymentStatus] }} · {{ order.priceVnd | currency:'VND':'symbol':'1.0-0' }}
              </small>
              @if (order.review) {
                <p>Bạn đã đánh giá {{ order.review.rating }}/5 sao@if (order.review.comment) { · “{{ order.review.comment }}” }</p>
              }
            </div>
            @if (order.canCancel) {
              <button type="button" class="button button-outline" [disabled]="busy()" (click)="cancel(order.id)">Hủy đơn</button>
            }
            @if (order.canReview) {
              <button type="button" class="button button-gold" [disabled]="busy()" (click)="start(order.id)">Đánh giá</button>
            }
            @if (reviewing() === order.id) {
              <form class="review" (ngSubmit)="submit(order.id)">
                <fieldset>
                  <legend>Mức hài lòng</legend>
                  <div class="stars">
                    @for (n of [1, 2, 3, 4, 5]; track n) {
                      <label class="checkbox"><input type="radio" name="rating" [value]="n" [ngModel]="rating()"
                        (ngModelChange)="rating.set($event)" required>{{ n }} sao</label>
                    }
                  </div>
                </fieldset>
                <label>Nhận xét (không bắt buộc)
                  <textarea name="comment" rows="3" maxlength="1000" [ngModel]="comment()"
                    (ngModelChange)="comment.set($event)"></textarea>
                </label>
                <p class="muted">Mỗi đơn chỉ được đánh giá một lần.</p>
                <div class="actions">
                  <button type="submit" class="button button-gold" [disabled]="busy() || !rating()">Gửi đánh giá</button>
                  <button type="button" class="button button-outline" [disabled]="busy()" (click)="reviewing.set(null)">Hủy</button>
                </div>
              </form>
            }
          </li>
        } @empty {
          @if (!loading()) { <li>Bạn chưa có đơn nào.</li> }
        }
      </ul>
    </section>
  `,
  styles: `
    .review { flex-basis: 100%; }
    .stars { display: flex; flex-wrap: wrap; gap: .5rem; }
  `,
})
export class OrdersPage {
  private readonly api = inject(HomeCareApi);
  readonly statusLabel = STATUS_LABEL;
  readonly paymentLabel = PAYMENT_LABEL;
  readonly slot = slot;
  readonly orders = signal<Order[]>([]);
  readonly loading = signal(true);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly reviewing = signal<string | null>(null);
  readonly rating = signal(0);
  readonly comment = signal('');

  constructor() { void this.load(); }

  async load() {
    this.loading.set(true);
    try {
      this.orders.set(await this.api.get<Order[]>('/account/orders'));
    } catch (e) {
      this.error.set(message(e, 'Không tải được danh sách đơn.'));
    } finally {
      this.loading.set(false);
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
