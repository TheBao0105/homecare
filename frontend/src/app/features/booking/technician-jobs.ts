import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { HomeCareApi, message } from '../../core/api';
import { Booking, BookingDetail, StatusBadge, slot } from './booking-shared';

/** Công việc được giao cho kỹ thuật viên đang đăng nhập: bắt đầu, hoàn thành và ghi kết quả. */
@Component({
  imports: [FormsModule, StatusBadge],
  template: `
    <div class="section-heading"><h1>Công việc của tôi</h1></div>
    <div class="tabs" role="group" aria-label="Loại công việc">
      <button type="button" [attr.aria-pressed]="!finished()" (click)="show(false)">Đang được giao</button>
      <button type="button" [attr.aria-pressed]="finished()" (click)="show(true)">Đã hoàn thành</button>
    </div>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @if (feedback()) { <p class="notice success" role="status">{{ feedback() }}</p> }
    <section class="panel">
      @if (jobs(); as list) {
        <ul class="items">
          @for (job of list; track job.id) {
            <li>
              <div>
                <strong>{{ job.serviceName }}</strong> <hc-booking-status [status]="job.status" />
                <p>{{ slot(job) }}</p>
                <p>{{ job.streetAddress }} · {{ job.areaName }}</p>
                <p>Khách: {{ job.customer.fullName }}@if (job.customer.phone) { · <a [href]="'tel:' + job.customer.phone">{{ job.customer.phone }}</a> }</p>
                @if (job.customerNote) { <p>Ghi chú của khách: {{ job.customerNote }}</p> }
                @if (job.resultNote) { <p>Kết quả: {{ job.resultNote }}</p> }
                @if (completing() === job.id) {
                  <form class="result" (ngSubmit)="complete(job)">
                    <label>Kết quả công việc
                      <textarea name="resultNote" rows="3" maxlength="1000" required [(ngModel)]="resultNote"
                                placeholder="Ví dụ: đã vệ sinh dàn lạnh, thay ron, máy chạy ổn định"></textarea>
                    </label>
                    <div class="actions">
                      <button class="button button-primary" type="submit" [disabled]="busy() || !resultNote.trim()">Xác nhận hoàn thành</button>
                      <button class="button button-outline" type="button" (click)="completing.set('')">Để sau</button>
                    </div>
                  </form>
                }
              </div>
              @if (job.status === 'CONFIRMED') {
                <button class="button button-primary" type="button" [disabled]="busy()" (click)="start(job)">Bắt đầu</button>
              } @else if (job.status === 'IN_PROGRESS' && completing() !== job.id) {
                <button class="button button-gold" type="button" [disabled]="busy()" (click)="openComplete(job)">Hoàn thành</button>
              }
            </li>
          } @empty {
            <li>{{ finished() ? 'Chưa có công việc hoàn thành.' : 'Chưa có công việc đang hoặc sắp thực hiện.' }}</li>
          }
        </ul>
      } @else if (!error()) {
        <p role="status">Đang tải công việc…</p>
      }
    </section>
  `,
  styles: `.result { margin-top: .8rem; }`,
})
export class TechnicianJobsPage {
  private readonly api = inject(HomeCareApi);
  readonly slot = slot;
  readonly finished = signal(false);
  readonly jobs = signal<Booking[] | null>(null);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly busy = signal(false);
  readonly completing = signal('');
  resultNote = '';
  private version = 0;

  constructor() {
    void this.load();
  }

  show(finished: boolean) {
    this.finished.set(finished);
    this.feedback.set('');
    this.completing.set('');
    void this.load();
  }

  openComplete(job: Booking) {
    this.resultNote = '';
    this.completing.set(job.id);
  }

  async start(job: Booking) {
    await this.act(job, 'start', undefined, 'Đã bắt đầu công việc.');
  }

  async complete(job: Booking) {
    if (!this.resultNote.trim()) return;
    await this.act(job, 'complete', { resultNote: this.resultNote.trim() }, 'Đã ghi nhận hoàn thành công việc.');
  }

  private async act(job: Booking, action: 'start' | 'complete', body: unknown, done: string) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    try {
      await this.api.mutate<BookingDetail>('POST', `/technician/jobs/${job.id}/${action}`, body);
      this.completing.set('');
      this.feedback.set(done);
    } catch (error) {
      this.error.set(message(error, 'Không cập nhật được công việc.'));
    } finally {
      this.busy.set(false);
      await this.load();
    }
  }

  private async load() {
    const version = ++this.version;
    try {
      const jobs = await this.api.get<Booking[]>('/technician/jobs?scope=' + (this.finished() ? 'done' : 'active'));
      if (version === this.version) this.jobs.set(jobs);
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được công việc.'));
    }
  }
}
