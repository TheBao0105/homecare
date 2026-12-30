import { Component, input } from '@angular/core';
import { stamp } from '../../core/booking';
import { BookingEvent } from './booking-shared';

const ACTION_LABEL: Record<BookingEvent['action'], string> = {
  RESCHEDULED: 'Đổi lịch hẹn', CREATED: 'Tạo yêu cầu đặt lịch', ASSIGNED: 'Phân công kỹ thuật viên', REASSIGNED: 'Đổi kỹ thuật viên',
  STARTED: 'Bắt đầu thực hiện', COMPLETED: 'Hoàn thành công việc', CANCELLED: 'Hủy đơn',
};

const ROLE_LABEL: Record<string, string> = {
  SYSTEM: 'Tự động', CUSTOMER: 'Khách hàng', TECHNICIAN: 'Kỹ thuật viên', ADMIN: 'Điều phối viên',
};

@Component({
  selector: 'hc-booking-history',
  templateUrl: './booking-history.html',
  styleUrl: './booking-history.css',
})
export class BookingHistory {
  readonly events = input.required<BookingEvent[]>();
  readonly showNames = input(false);
  readonly when = stamp;
  action(event: BookingEvent) { return ACTION_LABEL[event.action]; }
  role(event: BookingEvent) { return ROLE_LABEL[event.actorRole] ?? event.actorRole; }
}
