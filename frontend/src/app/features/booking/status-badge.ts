import { Component, input } from '@angular/core';
import { BookingStatus, STATUS_LABEL } from './booking-shared';

@Component({
  selector: 'hc-booking-status',
  templateUrl: './status-badge.html',
  styleUrl: './status-badge.css',
})
export class StatusBadge {
  readonly status = input.required<BookingStatus>();
  label() { return STATUS_LABEL[this.status()]; }
}
