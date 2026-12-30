import { CurrencyPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, effect, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { HomeCareApi, Role, message } from '../../core/api';
import { localStamp } from '../../core/booking';
import { Booking, STATUS_LABEL, BookingStatus, orderPath } from './booking-shared';
import { VisitPicker } from './visit-picker';

interface LineInput {
  type: 'LABOR' | 'PART' | 'MATERIAL';
  description: string;
  quantity: number;
  unit: string;
  unitPrice: number;
}
interface Line extends LineInput { id: string; approved: boolean | null }
interface Quote {
  id: string; version: number; totalVnd: number; approvedVnd: number | null; createdMs: number;
  decidedMs: number | null; technicianName: string; decidedBy: string | null; items: Line[];
  status: 'SENT' | 'PARTIALLY_APPROVED' | 'APPROVED' | 'REJECTED' | 'SUPERSEDED';
}
interface Summary {
  surveyId: string; repairId: string | null; surveyFee: number; repairStatus: BookingStatus | null;
  repairMinutes: number; quotes: Quote[];
}

const newLine = (): LineInput => ({ type: 'LABOR', description: '', quantity: 1, unit: 'lần', unitPrice: 0 });

@Component({
  selector: 'hc-quotes',
  imports: [FormsModule, CurrencyPipe, VisitPicker, RouterLink],
  templateUrl: './quotes.html',
  styleUrl: './quotes.css',
})
export class Quotes {
  private readonly api = inject(HomeCareApi);
  readonly role = input.required<Role>();
  readonly order = input.required<{ id: string; workKind?: string; status: string }>();
  readonly customerBooking = input<Booking>();
  readonly status = STATUS_LABEL;
  readonly types = { LABOR: 'Tiền công', PART: 'Linh kiện', MATERIAL: 'Vật tư' };
  readonly states = {
    SENT: 'Chờ khách duyệt', APPROVED: 'Đã duyệt', PARTIALLY_APPROVED: 'Duyệt một phần',
    REJECTED: 'Từ chối toàn bộ', SUPERSEDED: 'Đã thay thế',
  };
  readonly stamp = localStamp;
  readonly summary = signal<Summary | null>(null);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly busy = signal(false);
  readonly editing = signal(false);
  decisions: Record<string, boolean> = {};
  draft: LineInput[] = [];
  private requestId = '';
  private previous = 0;
  private request = 0;

  constructor() {
    effect(() => {
      this.order();
      this.editing.set(false);
      this.summary.set(null);
      this.feedback.set('');
      void this.load();
    });
  }

  private path() { return orderPath(this.role(), this.order().id) + '/quotes'; }

  async load(keepError = false) {
    const version = ++this.request;
    if (!keepError) this.error.set('');
    try {
      const snapshot = await this.api.get<Summary>(this.path());
      if (version !== this.request) return;
      if (snapshot.quotes[0]?.id !== this.summary()?.quotes[0]?.id) {
        this.decisions = {};
        this.editing.set(false);
      }
      this.summary.set(snapshot);
    } catch (e) {
      if (version === this.request) this.error.set(message(e, 'Không tải được báo giá.'));
    }
  }

  canDecide(q: Quote) { return this.role() === 'CUSTOMER' && this.order().workKind === 'SURVEY' && q.status === 'SENT'; }
  choose(q: Quote, value: boolean) { this.decisions = Object.fromEntries(q.items.map(item => [item.id, value])); }
  complete(q: Quote) { return q.items.every(line => this.decisions[line.id] !== undefined); }
  chosenTotal(q: Quote) {
    return q.items.reduce((sum, item) => sum + (this.decisions[item.id] ? item.quantity * item.unitPrice : 0), 0);
  }

  decide(q: Quote) {
    if (!this.canDecide(q) || !this.complete(q)) return;
    return this.save(this.path() + '/' + q.version + '/decision',
      { items: q.items.map(line => ({ itemId: line.id, approved: this.decisions[line.id] })) },
      'Đã gửi quyết định cho thợ.');
  }

  edit(current?: Quote) {
    this.previous = current?.version ?? 0;
    this.requestId = crypto.randomUUID();
    this.draft = current?.items.map(({type, description, unit, quantity, unitPrice}) =>
      ({type, description, unit, quantity, unitPrice})) ?? [newLine()];
    this.editing.set(true);
    this.feedback.set('');
  }

  add() { this.draft.push({ ...newLine(), type:'PART', unit:'cái' }); }
  draftTotal() { return this.draft.reduce((sum, line) => sum + line.unitPrice * line.quantity, 0); }
  valid() {
    return this.draft.length > 0 && this.draftTotal() <= 1_000_000_000 && this.draft.every(line =>
      line.description.trim() && line.unit.trim() && Number.isInteger(line.quantity) &&
      line.quantity > 0 && line.quantity <= 10000 && Number.isInteger(line.unitPrice) && line.unitPrice >= 0);
  }

  submit() {
    if (!this.valid() || !this.editing()) return;
    return this.save(this.path(), {requestId:this.requestId, expectedVersion:this.previous, items:this.draft},
      'Đã gửi báo giá cho khách.');
  }

  private async save(path: string, body: unknown, text: string) {
    if (this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    const version = ++this.request;
    try {
      const data = await this.api.mutate<Summary>('POST', path, body);
      if (version !== this.request) return;
      this.summary.set(data);
      this.editing.set(false);
      this.feedback.set(text);
    } catch (e) {
      if (version !== this.request) return;
      this.error.set(message(e, 'Không lưu được báo giá.'));
      if (e instanceof HttpErrorResponse && e.status === 409) await this.load(true);
    } finally {
      this.busy.set(false);
    }
  }
}
