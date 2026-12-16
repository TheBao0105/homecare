import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HomeCareApi, message } from '../../core/api';
import { Booking, STATUS_LABEL, slot } from '../../core/booking';

@Component({
  selector: 'hc-jobs',
  imports: [FormsModule],
  template: `
    <h1>Việc của tôi</h1>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @if (feedback()) { <p class="notice success" role="status">{{ feedback() }}</p> }
    <section class="panel">
      <ul class="items">
        @for (job of jobs(); track job.id) {
          <li>
            <div>
              <strong>{{ job.serviceName }}</strong>
              <p>{{ slot(job) }} · {{ job.addressText }}, {{ job.areaName }}</p>
              <p>Khách: {{ job.customerName }}@if (job.customerPhone) { · {{ job.customerPhone }} }</p>
              @if (job.customerNote) { <p>Ghi chú của khách: {{ job.customerNote }}</p> }
              <small>{{ statusLabel[job.status] }}</small>
            </div>
            @if (job.status === 'ASSIGNED') {
              <button type="button" class="button button-gold" [disabled]="busy()" (click)="start(job.id)">Bắt đầu</button>
            }
            @if (job.status === 'IN_PROGRESS') {
              <form class="finish" (ngSubmit)="complete(job.id)">
                <label>Ghi chú kết quả
                  <textarea name="note" rows="2" maxlength="500" [ngModel]="note()" (ngModelChange)="note.set($event)"></textarea>
                </label>
                <button type="submit" class="button button-gold" [disabled]="busy()">Hoàn thành</button>
              </form>
            }
          </li>
        } @empty { <li>Chưa có việc đang hoặc sắp thực hiện.</li> }
      </ul>
    </section>
  `,
  styles: '.finish { flex-basis: 100%; }',
})
export class JobsPage {
  private readonly api = inject(HomeCareApi);
  readonly statusLabel = STATUS_LABEL;
  readonly slot = slot;
  readonly jobs = signal<Booking[]>([]);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly note = signal('');

  constructor() { void this.load(); }

  async load() {
    try { this.jobs.set(await this.api.get<Booking[]>('/account/jobs')); }
    catch (e) { this.error.set(message(e, 'Không tải được việc được giao.')); }
  }

  start(id: string) { return this.act(`/account/jobs/${id}/start`, undefined, 'Đã bắt đầu thực hiện.'); }
  complete(id: string) {
    return this.act(`/account/jobs/${id}/complete`, { note: this.note().trim() || null }, 'Đã hoàn thành việc.');
  }

  private async act(path: string, body: unknown, done: string) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      await this.api.mutate('POST', path, body);
      this.note.set('');
      this.feedback.set(done);
    } catch (e) { this.error.set(message(e, 'Không thực hiện được thao tác.')); }
    finally { this.busy.set(false); }
    await this.load();
  }
}
