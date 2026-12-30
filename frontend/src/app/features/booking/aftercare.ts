import { Component, afterRenderEffect, effect, inject, input, signal, viewChild } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HomeCareApi, message } from '../../core/api';
import { Booking } from './booking-shared';
import { TicketDetail, Warranty, categories } from './aftercare-shared';
import { Coverage } from './coverage';
import { TicketHistory } from './ticket-history';
import { PhotoPicker } from './photo-picker';
import { VisitPicker } from './visit-picker';

@Component({
  selector: 'hc-aftercare',
  imports: [FormsModule, RouterLink, PhotoPicker, Coverage, TicketHistory, VisitPicker],
  templateUrl: './aftercare.html',
  styleUrl: './aftercare.css',
})
export class Aftercare {
  private readonly api = inject(HomeCareApi);
  readonly booking = input.required<Booking>();
  readonly query = toSignal(inject(ActivatedRoute).queryParamMap);
  readonly picker = viewChild(PhotoPicker);
  readonly tickets = signal<TicketDetail[]>([]);
  readonly warranty = signal<Warranty | null>(null);
  readonly categories = categories;
  readonly keys = Object.keys(categories) as Array<keyof typeof categories>;
  readonly editing = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  category = 'QUALITY';
  description = '';
  private requestId = '';
  private version = 0;

  constructor() {
    afterRenderEffect(() => {
      const id = this.query()?.get('ticket');
      if (id && this.tickets().some(item => item.ticket.id === id)) {
        document.getElementById('ticket-' + id)?.scrollIntoView?.({ block: 'start' });
      }
    });
    effect(() => {
      this.booking();
      this.editing.set(false);
      this.tickets.set([]);
      this.warranty.set(null);
      void this.load();
    });
  }

  async load() {
    const path = '/bookings/' + this.booking().id;
    const version = ++this.version;
    this.error.set('');
    try {
      const [coverage, tickets] = await Promise.all([
        this.api.get<Warranty>(path + '/warranty'), this.api.get<TicketDetail[]>(path + '/complaints'),
      ]);
      if (version !== this.version) return;
      this.warranty.set(coverage);
      this.tickets.set(tickets);
    } catch (e) {
      if (version === this.version) this.error.set(message(e, 'Không tải được thông tin sau dịch vụ.'));
    }
  }

  begin() {
    this.requestId = crypto.randomUUID();
    this.description = '';
    this.feedback.set('');
    this.editing.set(true);
  }

  async send() {
    if (this.busy() || !this.description.trim() || !this.picker()?.ready()) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const result = await this.api.mutate<TicketDetail>('POST', '/bookings/' + this.booking().id + '/complaints', {
        category: this.category, description: this.description.trim(), requestId: this.requestId,
        attachmentIds: this.picker()?.ids(),
      });
      this.editing.set(false);
      this.feedback.set('Đã tiếp nhận phiếu ' + result.ticket.id.slice(0, 8) + '.');
      await this.load();
    } catch (e) {
      this.error.set(message(e, 'Không gửi được khiếu nại.'));
    } finally {
      this.busy.set(false);
    }
  }
}
