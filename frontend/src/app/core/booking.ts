import type { HomeCareApi } from './api';

export type BookingStatus = 'PENDING' | 'ASSIGNED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
export type PaymentStatus = 'UNPAID' | 'PAID' | 'FREE';

export interface Booking {
  id: string; customerName: string; customerPhone: string | null; serviceName: string;
  areaId: string; areaName: string; addressText: string; startsAt: string; endsAt: string;
  durationMinutes: number; status: BookingStatus; technicianId: string | null; technicianName: string | null;
  priceVnd: number; paymentStatus: PaymentStatus; cashRequested?: boolean; revision: number;
  workKind?: 'STANDARD' | 'SURVEY' | 'REPAIR' | 'REWORK'; requiresPhotos?: boolean; photoCount?: number;
  customerNote?: string | null; technicianNote?: string | null;
}
export interface BookingPage { items: Booking[]; total: number; }
interface Suggestion { technicianId: string; fullName: string; phone: string | null; jobsThatDay: number; }
export type PaymentMethod = 'CASH' | 'SEPAY';
type SePayMode = 'TEST' | 'LIVE';
interface Receipt { amountVnd: number; paidAt: string | null; method: PaymentMethod; sePayMode?: SePayMode | null; }
interface Payment {
  status: PaymentStatus; amountVnd: number; paidAt: string | null; method?: PaymentMethod | null; sePayMode?: SePayMode | null;
}
interface Review { rating: number; comment: string | null; createdAt: string; }
interface HistoryItem { at: string; actor: string; action: string; detail: string; }
export interface BookingDetail {
  booking: Booking; suggestions: Suggestion[]; payment: Payment; review: Review | null; history: HistoryItem[];
}
export interface Order {
  id: string; serviceName: string; areaName: string; addressText: string; startsAt: string; endsAt: string;
  status: BookingStatus; technicianName: string | null; priceVnd: number; paymentStatus: PaymentStatus; cashRequested?: boolean;
  review: Review | null; canReview: boolean; canCancel?: boolean; canPaySePay?: boolean;
  sePayMode?: SePayMode; receipt?: Receipt | null;
}
export interface SePayCheckout {
  bookingId: string; mode: SePayMode; bank: string; account: string; amountVnd: number; content: string; qrUrl: string | null;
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
export const PAYMENT_LABEL: Record<PaymentStatus, string> = { UNPAID: 'Chưa thu tiền', PAID: 'Đã thu tiền', FREE: 'Bảo hành miễn phí' };
export const METHOD_LABEL: Record<PaymentMethod, string> = { CASH: 'Tiền mặt', SEPAY: 'Chuyển khoản qua SePay' };

export function needsPayment(order: Order) {
  return order.status !== 'CANCELLED' && order.paymentStatus === 'UNPAID' && order.priceVnd > 0;
}

export async function loadOrder(api: HomeCareApi, id: string) {
  const orders = await api.get<Order[]>('/account/orders?bookingId=' + encodeURIComponent(id));
  return orders.find(item => item.id === id) ?? null;
}

const vietnamZone = 'Asia/Ho_Chi_Minh';
const localDateTime = new Intl.DateTimeFormat('vi-VN', {
  timeZone: vietnamZone, dateStyle: 'short', timeStyle: 'short',
});

export function localStamp(ms: number) {
  return localDateTime.format(ms);
}

export function todayVN() {
  return new Date().toLocaleDateString('sv-SE', { timeZone: vietnamZone });
}

export function addDays(day: string, days: number) {
  const date = new Date(day + 'T00:00:00Z');
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

/** Appointment times already use local Vietnam time, without an offset. */
export function dayOf(iso: string) {
  return `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)}`;
}
export function timeOf(iso: string) { return iso.slice(11, 16); }
export function slot(value: { startsAt: string; endsAt: string }) {
  return `${dayOf(value.startsAt)} · ${timeOf(value.startsAt)}–${timeOf(value.endsAt)}`;
}
export function stamp(iso: string) { return `${dayOf(iso)} ${timeOf(iso)}`; }
