import { Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { localStamp } from '../../core/booking';
import { categories, Ticket, TicketDetail, ticketStatus, Warranty } from '../booking/aftercare-shared';
import { Coverage } from '../booking/coverage';
import { TicketHistory } from '../booking/ticket-history';

interface Page { items: Ticket[]; total: number }
const base = '/admin/complaints';

@Component({
  imports: [FormsModule, RouterLink, TicketHistory, Coverage],
  templateUrl: './complaints.html',
  styleUrl: './complaints.css',
})
export class ComplaintsPage {
  private readonly api = inject(HomeCareApi);
  readonly labels = ticketStatus;
  readonly categories = categories;
  readonly keys = Object.keys(ticketStatus) as (keyof typeof ticketStatus)[];
  readonly stamp = localStamp;
  readonly page = signal<Page>({items:[],total:0});
  readonly index = signal(0);
  readonly filter = signal('');
  readonly selected = signal<TicketDetail | null>(null);
  readonly coverage = signal<Warranty | null>(null);
  readonly busy = signal(false);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  private request = 0;
  private selection = 0;
  reply = '';
  internalNote = '';
  action = 'PROCESSING';

  constructor() {
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      const booking = params.get('order');
      void this.load(0);
      if (booking) void this.fromOrder(booking, params.get('ticket'));
    });
  }

  private async fromOrder(id: string, ticketId: string | null) {
    const version = ++this.selection;
    try {
      const rows = await this.api.get<TicketDetail[]>('/admin/bookings/' + encodeURIComponent(id) + '/complaints');
      if (version !== this.selection) return;
      const target = ticketId ? rows.find(row => row.ticket.id === ticketId) : rows[0];
      if (target) await this.open(target.ticket);
      else {
        this.selected.set(null);
        this.error.set('Không tìm thấy phiếu khiếu nại của đơn này.');
      }
    } catch (e) {
      if (version === this.selection) this.error.set(message(e, 'Không tìm thấy phiếu cho đơn.'));
    }
  }

  async load(page: number) {
    const version = ++this.request;
    this.loading.set(true);
    const params = new URLSearchParams({ page:String(page), size:'15' });
    if (this.filter()) params.set('status', this.filter());
    try {
      const result = await this.api.get<Page>(base + '?' + params);
      if (version !== this.request) return;
      if (page > 0 && result.items.length === 0) return void this.load(page - 1);
      this.page.set(result);
      this.index.set(page);
    } catch (e) {
      if (version === this.request) this.error.set(message(e, 'Không tải được danh sách phiếu.'));
    } finally {
      if (version === this.request) this.loading.set(false);
    }
  }

  async open(item: Ticket) {
    const version = ++this.selection;
    this.error.set('');
    this.feedback.set('');
    this.busy.set(true);
    try {
      const [detail, warranty] = await Promise.all([
        this.api.get<TicketDetail>(base + '/' + item.id),
        this.api.get<Warranty>('/admin/bookings/' + item.bookingId + '/warranty'),
      ]);
      if (version !== this.selection) return;
      this.coverage.set(warranty);
      this.show(detail);
      if (window.innerWidth < 841) document.getElementById('ticket-detail')?.scrollIntoView?.({ block: 'start' });
    } catch (e) {
      if (version === this.selection) this.error.set(message(e, 'Không mở được phiếu.'));
    } finally {
      if (version === this.selection) this.busy.set(false);
    }
  }

  private show(data: TicketDetail) {
    this.selected.set(data);
    this.reply = '';
    this.internalNote = '';
    this.action = data.ticket.status === 'RESOLVED' ? 'CLOSED' : 'PROCESSING';
  }

  decision() { return this.action === 'APPROVED' || this.action === 'REJECTED'; }

  async save() {
    const detail = this.selected();
    if (!detail || this.busy() || !this.reply.trim() || (this.action === 'APPROVED' && !detail.eligible)) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    const path = base + '/' + detail.ticket.id;
    const internalNote = this.internalNote.trim();
    try {
      const result = this.decision()
        ? await this.api.mutate<TicketDetail>('POST', path + '/warranty-decision', { decision: this.action, reason: this.reply.trim(), internalNote })
        : await this.api.mutate<TicketDetail>('PATCH', path, { status: this.action, message: this.reply.trim(), internalNote });
      this.show(result);
      this.feedback.set('Đã cập nhật phiếu và gửi thông báo cho khách.');
      await this.load(this.index());
    } catch (e) {
      this.error.set(message(e, 'Chưa cập nhật được phiếu.'));
    } finally {
      this.busy.set(false);
    }
  }
}
