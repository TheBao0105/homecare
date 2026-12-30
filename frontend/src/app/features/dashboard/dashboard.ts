import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { DashboardSummary, dayOf } from '../../core/booking';
import { onBookingCompleted } from '../../core/booking-completions';

@Component({
  selector: 'hc-dashboard',
  imports: [CurrencyPipe, FormsModule, RouterLink],
  templateUrl: './dashboard.html',
  styleUrl: './dashboard.css',
})
export class DashboardPage {
  private readonly api = inject(HomeCareApi);
  readonly day = dayOf;
  readonly from = signal('');
  readonly to = signal('');
  readonly summary = signal<DashboardSummary | null>(null);
  readonly loading = signal(false);
  readonly error = signal('');

  private query = '';
  private version = 0;

  constructor() {
    onBookingCompleted(() => void this.fetchSummary(true));
    void this.load(true);
  }

  async load(initial = false) {
    if (!initial && (!this.from() || !this.to())) return;
    this.loading.set(true);
    this.error.set('');
    // The first request lets the server choose the default range (the last 7 days).
    this.query = initial ? '' : `?from=${this.from()}&to=${this.to()}`;
    await this.fetchSummary(false);
  }

  private async fetchSummary(background: boolean) {
    const version = ++this.version;
    try {
      const result = await this.api.get<DashboardSummary>('/admin/dashboard' + this.query);
      if (version !== this.version) return;
      if (!background || !this.summary()) {
        this.from.set(result.from);
        this.to.set(result.to);
      }
      this.summary.set(result);
      this.query = `?from=${result.from}&to=${result.to}`;
    } catch (e) {
      if (version === this.version) this.error.set(message(e, 'Không tải được số liệu.'));
    } finally {
      if (version === this.version) this.loading.set(false);
    }
  }
}
