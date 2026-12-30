import type { BookingStatus, Photo } from './booking-shared';

export const ticketStatus = {
  OPEN: 'Mới tiếp nhận', PROCESSING: 'Đang xử lý', RESOLVED: 'Đã giải quyết', CLOSED: 'Đã đóng',
};
export const categories = { QUALITY: 'Chất lượng dịch vụ', DAMAGE: 'Hư hỏng tài sản',
  BILLING: 'Chi phí', CONDUCT: 'Thái độ phục vụ', OTHER: 'Vấn đề khác' };
export const coverageLabels = {
  ACTIVE: 'Còn bảo hành', EXPIRED: 'Đã hết hạn', NOT_APPLICABLE: 'Không áp dụng', UNKNOWN: 'Chưa có thông tin',
};
export interface Ticket {
  id: string; bookingId: string; serviceName: string; customerName: string; description: string;
  status: keyof typeof ticketStatus; category: keyof typeof categories; handler: string | null;
  decision: 'APPROVED' | 'REJECTED' | null; decisionReason: string | null; reworkId: string | null;
  reworkStatus: BookingStatus | null; createdMs: number; updatedMs: number;
}
export interface TicketDetail {
  ticket: Ticket; eligible: boolean; evidence: Photo[];
  history: {seq: number; status: keyof typeof ticketStatus; author: string; message: string; internalNote?: string; createdMs: number}[];
}
export interface Warranty {
  originalId: string;
  coverage: {status: keyof typeof coverageLabels; issuedOn: string | null; expiresOn: string | null;
    days: number; scope: string};
  visits: {id: string; complaintId: string; startsAt: string; status: BookingStatus; resultNote: string | null}[];
}
