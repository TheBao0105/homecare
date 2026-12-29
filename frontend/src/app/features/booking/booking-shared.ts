import { Component, input } from '@angular/core';
import { HttpErrorResponse } from '@angular/common/http';
import { Offering } from '../../core/api';

export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
export interface Person { id: string; fullName: string; phone: string | null; }
export interface Booking {
  id: string; status: BookingStatus; serviceId: string; serviceName: string; categoryCode: string; unit: string;
  priceVnd: number; durationMinutes: number; addressId: string; addressLabel: string; streetAddress: string;
  areaId: string; areaName: string; startsAt: string; endsAt: string; customerNote: string; resultNote: string | null;
  customer: Person; technician: Person | null; revision: number; createdAt: string; updatedAt: string;
}
export interface BookingEvent {
  seq: number; action: 'CREATED' | 'ASSIGNED' | 'REASSIGNED' | 'STARTED' | 'COMPLETED' | 'CANCELLED';
  fromStatus: BookingStatus | null; toStatus: BookingStatus; actorName: string; actorRole: string;
  technicianName: string | null; reason: string | null; at: string;
}
export interface BookingDetail { booking: Booking; history: BookingEvent[]; customerMayCancel: boolean; }
export interface BookingPage { items: Booking[]; total: number; page: number; size: number; }
export interface BookingRules {
  leadMinutes: number; horizonDays: number; openTime: string; closeTime: string; slotMinutes: number;
  cancelCutoffMinutes: number;
}
export interface BookingRequest {
  serviceId: string; addressId: string; revision: number; startsAt: string; note: string;
}
export interface ServiceChanged { service: Offering; }

export const STATUS_LABEL: Record<BookingStatus, string> = {
  PENDING: 'Chờ xác nhận', CONFIRMED: 'Đã xác nhận', IN_PROGRESS: 'Đang thực hiện',
  COMPLETED: 'Hoàn thành', CANCELLED: 'Đã hủy',
};

const ACTION_LABEL: Record<BookingEvent['action'], string> = {
  CREATED: 'Tạo yêu cầu đặt lịch', ASSIGNED: 'Phân công kỹ thuật viên', REASSIGNED: 'Đổi kỹ thuật viên',
  STARTED: 'Bắt đầu thực hiện', COMPLETED: 'Hoàn thành công việc', CANCELLED: 'Hủy đơn',
};

const ROLE_LABEL: Record<string, string> = {
  CUSTOMER: 'Khách hàng', TECHNICIAN: 'Kỹ thuật viên', ADMIN: 'Điều phối viên',
};

const WEEKDAY = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];

function day(value: string) {
  const [y, m, d] = value.split('T')[0].split('-');
  return `${d}/${m}/${y}`;
}

const clock = (value: string) => value.split('T')[1]?.slice(0, 5) ?? '';

/** "2026-12-20T16:00:00" → "20/12/2026 16:00" (giờ Việt Nam do máy chủ trả về). */
export function when(value: string): string {
  return `${day(value)} ${clock(value)}`;
}

/** Khung giờ hẹn: "T7, 27/12/2026 · 09:00–10:00". */
export function slot(booking: Pick<Booking, 'startsAt' | 'endsAt'>): string {
  const weekday = WEEKDAY[new Date(booking.startsAt.split('T')[0] + 'T00:00:00Z').getUTCDay()];
  return `${weekday}, ${day(booking.startsAt)} · ${clock(booking.startsAt)}–${clock(booking.endsAt)}`;
}

export function changedService(error: unknown): Offering | null {
  return error instanceof HttpErrorResponse && error.status === 409 && error.error?.service
    ? (error.error as ServiceChanged).service : null;
}

@Component({
  selector: 'hc-booking-status',
  template: `<span class="badge" [attr.data-status]="status()">{{ label() }}</span>`,
  styles: `
    :host { display: inline-block; margin-left: .35rem; vertical-align: middle; }
    .badge { display: inline-block; border-radius: .45rem; padding: .15rem .5rem; font-size: .82rem;
      font-weight: 600; background: var(--paper); color: var(--muted); white-space: nowrap; }
    [data-status=PENDING] { background: #fff5dc; color: #7a5200; }
    [data-status=CONFIRMED] { background: #e5effa; color: #124476; }
    [data-status=IN_PROGRESS] { background: #ece6fb; color: #4a2f91; }
    [data-status=COMPLETED] { background: #e1f5ed; color: #12563e; }
    [data-status=CANCELLED] { background: #f3f0ef; color: #6b5d59; }
  `,
})
export class StatusBadge {
  readonly status = input.required<BookingStatus>();
  label() { return STATUS_LABEL[this.status()]; }
}

@Component({
  selector: 'hc-booking-history',
  template: `
    <ol class="booking-history">
      @for (event of events(); track event.seq) {
        <li>
          <strong>{{ action(event) }}</strong>
          <span class="muted">{{ when(event.at) }} · {{ role(event) }}{{ showNames() ? ' ' + event.actorName : '' }}</span>
          @if (event.technicianName && event.action !== 'STARTED' && event.action !== 'COMPLETED') {
            <span>Kỹ thuật viên: {{ event.technicianName }}</span>
          }
          @if (event.reason) { <span>Lý do: {{ event.reason }}</span> }
        </li>
      }
    </ol>
  `,
  styles: `
    .booking-history { list-style: none; margin: 0; padding: 0 0 0 1.1rem; border-left: 2px solid var(--line); }
    li { position: relative; display: grid; gap: .15rem; padding: 0 0 1rem .4rem; font-size: .92rem; }
    li::before { content: ''; position: absolute; left: -1.45rem; top: .35rem; width: .6rem; height: .6rem;
      border-radius: 50%; background: var(--brand); }
    li:last-child { padding-bottom: 0; }
  `,
})
export class BookingHistory {
  readonly events = input.required<BookingEvent[]>();
  readonly showNames = input(false);
  readonly when = when;
  action(event: BookingEvent) { return ACTION_LABEL[event.action]; }
  role(event: BookingEvent) { return ROLE_LABEL[event.actorRole] ?? event.actorRole; }
}
