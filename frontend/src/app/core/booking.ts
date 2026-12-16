export type BookingStatus = 'PENDING' | 'ASSIGNED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
export type PaymentStatus = 'UNPAID' | 'PAID';

export interface Booking {
  id: string; customerName: string; customerPhone: string | null; serviceName: string;
  areaId: string; areaName: string; addressText: string; startsAt: string; endsAt: string;
  durationMinutes: number; status: BookingStatus; technicianId: string | null; technicianName: string | null;
  priceVnd: number; paymentStatus: PaymentStatus; revision: number;
  customerNote?: string | null; technicianNote?: string | null;
}
export interface BookingPage { items: Booking[]; total: number; }
export interface Suggestion { technicianId: string; fullName: string; phone: string | null; jobsThatDay: number; }
export interface Payment { status: PaymentStatus; amountVnd: number; paidAt: string | null; }
export interface Review { rating: number; comment: string | null; createdAt: string; }
export interface HistoryItem { at: string; actor: string; action: string; detail: string; }
export interface BookingDetail {
  booking: Booking; suggestions: Suggestion[]; payment: Payment; review: Review | null; history: HistoryItem[];
}
export interface Order {
  id: string; serviceName: string; areaName: string; addressText: string; startsAt: string; endsAt: string;
  status: BookingStatus; technicianName: string | null; priceVnd: number; paymentStatus: PaymentStatus;
  review: Review | null; canReview: boolean; canCancel?: boolean;
}
export interface DashboardSummary {
  from: string; to: string; pendingOrders: number; completedOrders: number; collectedVnd: number;
}

export const STATUS_LABEL: Record<BookingStatus, string> = {
  PENDING: 'Chờ xử lý',
  ASSIGNED: 'Đã phân công',
  IN_PROGRESS: 'Đang thực hiện',
  COMPLETED: 'Đã hoàn thành',
  CANCELLED: 'Đã hủy',
};
export const PAYMENT_LABEL: Record<PaymentStatus, string> = { UNPAID: 'Chưa thu tiền', PAID: 'Đã thu tiền' };

/** Local Vietnam date and time arrive as ISO text without a zone, so they are shown as written. */
export function dayOf(iso: string) {
  return `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;
}
export function timeOf(iso: string) { return iso.slice(11, 16); }
export function slot(value: { startsAt: string; endsAt: string }) {
  return `${dayOf(value.startsAt)} · ${timeOf(value.startsAt)}–${timeOf(value.endsAt)}`;
}
export function stamp(iso: string) { return `${dayOf(iso)} ${timeOf(iso)}`; }
