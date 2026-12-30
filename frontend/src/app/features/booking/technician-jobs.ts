import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { WorkPhotos } from './work-photos';
import { StatusBadge } from './status-badge';
import { Quotes } from './quotes';
import { HomeCareApi, message } from '../../core/api';
import { onBookingCompleted } from '../../core/booking-completions';
import { Booking, BookingDetail, slot } from './booking-shared';

/** Công việc được giao cho kỹ thuật viên đang đăng nhập: bắt đầu, hoàn thành và ghi kết quả. */
@Component({
  imports: [FormsModule, StatusBadge, WorkPhotos, Quotes],
  templateUrl: './technician-jobs.html',
  styleUrl: './technician-jobs.css',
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
  readonly opened = signal('');
  readonly focus = signal('');
  resultNote = '';
  private version = 0;

  constructor() {
    onBookingCompleted(id => {
      // A local action already reloads the list in its finally block.
      if (this.busy()) return;
      if (id === this.completing()) this.completing.set('');
      void this.load(!!this.focus() && !this.jobs());
    });
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      const id = params.get('order') ?? '';
      this.focus.set(id);
      this.opened.set(id);
      this.finished.set(params.get('done') === '1');
      this.completing.set('');
      this.feedback.set('');
      this.error.set('');
      void this.load(true);
    });
  }

  show(finished: boolean) {
    this.opened.set('');
    this.focus.set('');
    this.error.set('');
    this.finished.set(finished);
    this.feedback.set('');
    this.completing.set('');
    void this.load();
  }

  needsPayment(job: Booking) {
    return job.priceVnd > 0 && job.paymentStatus === 'UNPAID';
  }

  private beginAction() {
    if (this.busy()) return false;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    return true;
  }

  async checkPayment() {
    if (!this.beginAction()) return;
    try {
      await this.load();
    } finally {
      this.busy.set(false);
    }
  }

  async collect(job: Booking) {
    if (!job.cashRequested || !this.needsPayment(job) || this.busy()) return;
    const amount = job.priceVnd.toLocaleString('vi-VN');
    if (window.confirm(`Bạn đã nhận đủ ${amount} ₫ tiền mặt từ ${job.customer.fullName}?`)) {
      await this.act(job, 'payment', undefined, 'Đã ghi nhận đủ tiền mặt.');
    }
  }

  openComplete(job: Booking) {
    if (this.needsPayment(job)) return;
    this.resultNote = '';
    this.completing.set(job.id);
  }

  async start(job: Booking) {
    if (job.cashRequested) return;
    await this.act(job, 'start', undefined, 'Đã bắt đầu công việc.');
  }

  async complete(job: Booking) {
    const resultNote = this.resultNote.trim();
    if (this.needsPayment(job) || !resultNote) return;
    await this.act(job, 'complete', { resultNote }, 'Đã ghi nhận hoàn thành công việc.');
  }

  private async act(job: Booking, action: 'start' | 'complete' | 'payment', body: unknown, done: string) {
    if (!this.beginAction()) return;
    try {
      await this.api.mutate<BookingDetail | void>('POST', `/technician/jobs/${job.id}/${action}`, body);
      this.completing.set('');
      this.feedback.set(done);
    } catch (error) {
      this.error.set(message(error, action === 'payment' ? 'Chưa xác nhận được tiền mặt. Hãy kiểm tra trạng thái đơn.' : 'Không cập nhật được công việc.'));
    } finally {
      this.busy.set(false);
      await this.load();
    }
  }

  private async load(fromNotice = false) {
    const version = ++this.version;
    try {
      const focused = this.focus();
      const base = '/technician/jobs';
      const selected = fromNotice && focused
        ? (await this.api.get<BookingDetail>(base + '/' + encodeURIComponent(focused))).booking
        : null;
      if (version !== this.version) return;
      if (selected) this.finished.set(selected.status === 'COMPLETED' || selected.status === 'CANCELLED');
      const jobs = await this.api.get<Booking[]>(base + '?scope=' + (this.finished() ? 'done' : 'active'));
      if (version === this.version) {
        const first = jobs.find(job => job.id === focused) ?? selected;
        this.jobs.set(first ? [first, ...jobs.filter(job => job.id !== focused)] : jobs);
      }
    } catch (error) {
      if (version === this.version) this.error.set(message(error, 'Không tải được công việc.'));
    }
  }
}
