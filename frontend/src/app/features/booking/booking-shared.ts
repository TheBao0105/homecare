import { HttpErrorResponse } from '@angular/common/http';
import type { Offering, Role } from '../../core/api';
import { type PaymentStatus, slot as formatSlot } from '../../core/booking';

// The booking API exposes CONFIRMED, while the dispatch and orders APIs expose ASSIGNED.
export type BookingStatus = 'PENDING' | 'CONFIRMED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
interface Person { id: string; fullName: string; phone: string | null; }
export interface Slot { startsAt: string; endsAt: string }
export interface AvailableDay { zone: string; slots: Slot[] }
export interface Photo {
  id: string;
  kind: 'CUSTOMER_REQUEST' | 'BEFORE' | 'AFTER' | 'COMPLAINT';
  ownerName: string;
  mine: boolean;
  createdMs: number;
}
export interface Booking {
  id: string; status: BookingStatus; serviceId: string; serviceName: string; categoryCode: string; unit: string;
  paymentStatus: PaymentStatus; cashRequested?: boolean; paidAmountVnd?: number | null;
  priceVnd: number; durationMinutes: number; addressId: string; addressLabel: string; streetAddress: string;
  areaId: string; areaName: string; startsAt: string; endsAt: string; customerNote: string; resultNote: string | null;
  workKind?: 'STANDARD' | 'SURVEY' | 'REPAIR' | 'REWORK'; requiresPhotos?: boolean; photoCount?: number;
  customer: Person; technician: Person | null; revision: number; createdAt: string; updatedAt: string;
}
export interface BookingEvent {
  seq: number; action: 'CREATED' | 'RESCHEDULED' | 'ASSIGNED' | 'REASSIGNED' | 'STARTED' | 'COMPLETED' | 'CANCELLED';
  fromStatus: BookingStatus | null; toStatus: BookingStatus; actorName: string; actorRole: string;
  technicianName: string | null; reason: string | null; at: string;
}
export interface BookingDetail { booking: Booking; history: BookingEvent[]; customerMayReschedule: boolean; customerMayCancel: boolean; }
export interface BookingPage { items: Booking[]; total: number; page: number; size: number; }
export interface BookingRules {
  leadMinutes: number; horizonDays: number; openTime: string; closeTime: string; slotMinutes: number;
  cancelCutoffMinutes: number;
}
export interface BookingRequest {
  serviceId: string; addressId: string; revision: number; startsAt: string; note: string; attachmentIds?: string[];
}

export const STATUS_LABEL: Record<BookingStatus, string> = {
  PENDING: 'Chờ phân công', CONFIRMED: 'Đã phân công', IN_PROGRESS: 'Đang thực hiện',
  COMPLETED: 'Hoàn thành', CANCELLED: 'Đã hủy',
};

const WEEKDAY = ['CN', 'T2', 'T3', 'T4', 'T5', 'T6', 'T7'];

export function slot(booking: Slot): string {
  const weekday = WEEKDAY[new Date(booking.startsAt.slice(0, 10)).getUTCDay()];
  return `${weekday}, ${formatSlot(booking)}`;
}

const orderPaths: Record<Role, string> = {
  ADMIN: '/admin/bookings/', TECHNICIAN: '/technician/jobs/', CUSTOMER: '/bookings/',
};

export function orderPath(role: Role, id: string) {
  return orderPaths[role] + id;
}

export function changedService(error: unknown): Offering | null {
  return error instanceof HttpErrorResponse && error.status === 409 ? error.error?.service ?? null : null;
}
