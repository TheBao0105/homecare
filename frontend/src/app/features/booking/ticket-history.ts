import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { localStamp } from '../../core/booking';
import { STATUS_LABEL } from './booking-shared';
import { TicketDetail, categories, ticketStatus } from './aftercare-shared';
import { PhotoList } from './photo-list';

@Component({
  selector: 'hc-ticket',
  imports: [PhotoList, RouterLink],
  templateUrl: './ticket-history.html',
  styleUrl: './ticket-history.css',
})
export class TicketHistory {
  readonly detail = input.required<TicketDetail>();
  readonly admin = input(false);
  readonly category = categories;
  readonly status = ticketStatus;
  readonly bookingStatus = STATUS_LABEL;
  readonly stamp = localStamp;
}
