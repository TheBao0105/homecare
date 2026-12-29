import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { DashboardSummary, dayOf } from '../../core/booking';

@Component({
  selector: 'hc-dashboard',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  template: `
    <div class="section-heading">
      <h1>Tổng quan</h1>
      <a class="text-link" routerLink="/dieu-phoi">Đến màn hình điều phối →</a>
    </div>
    <section class="panel" aria-labelledby="range-title">
      <h2 id="range-title">Khoảng ngày</h2>
      <form (ngSubmit)="load()">
        <div class="field-row">
          <label>Từ ngày<input type="date" name="from" [ngModel]="from()" (ngModelChange)="from.set($event)" required></label>
          <label>Đến ngày<input type="date" name="to" [ngModel]="to()" (ngModelChange)="to.set($event)" required></label>
        </div>
        <div class="actions"><button type="submit" class="button button-primary" [disabled]="loading()">Cập nhật</button></div>
      </form>
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      @if (loading()) { <p role="status">Đang tải số liệu…</p> }
    </section>
    @if (summary(); as s) {
      <div class="stats" aria-live="polite">
        <section class="panel stat">
          <h2>Đơn chờ</h2>
          <p class="value">{{ s.pendingOrders }}</p>
          <p class="muted">Đơn chưa phân công có ngày thực hiện từ {{ day(s.from) }} đến {{ day(s.to) }}.</p>
        </section>
        <section class="panel stat">
          <h2>Đơn hoàn thành</h2>
          <p class="value">{{ s.completedOrders }}</p>
          <p class="muted">Đơn hoàn thành trong khoảng ngày này.</p>
        </section>
        <section class="panel stat">
          <h2>Tiền đã thu</h2>
          <p class="value">{{ s.collectedVnd | currency:'VND':'symbol':'1.0-0' }}</p>
          <p class="muted">Tiền mặt ghi nhận tại nhà trong khoảng ngày này.</p>
        </section>
      </div>
    }
  `,
  styles: `
    .stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(14rem, 1fr)); gap: 1.25rem; margin-top: 1.25rem; }
    .stat h2 { font-size: 1rem; color: var(--muted); margin-bottom: .3rem; }
    .value { font-size: clamp(1.7rem, 4vw, 2.4rem); font-weight: 800; letter-spacing: -.03em; margin: 0 0 .4rem; }
    form { margin-bottom: .5rem; }
  `,
})
export class DashboardPage {
  private readonly api = inject(HomeCareApi);
  readonly day = dayOf;
  readonly from = signal('');
  readonly to = signal('');
  readonly summary = signal<DashboardSummary | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');

  constructor() { void this.load(true); }

  async load(initial = false) {
    if (!initial && (!this.from() || !this.to())) return;
    this.loading.set(true);
    this.error.set('');
    // The first request lets the server choose the default range (the last 7 days).
    const query = initial ? '' : `?from=${this.from()}&to=${this.to()}`;
    try {
      const result = await this.api.get<DashboardSummary>('/admin/dashboard' + query);
      this.summary.set(result);
      this.from.set(result.from);
      this.to.set(result.to);
    } catch (e) {
      this.error.set(message(e, 'Không tải được số liệu.'));
    } finally {
      this.loading.set(false);
    }
  }
}
