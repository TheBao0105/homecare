import { Component, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import { dayOf, stamp } from '../../core/booking';
import { STATUS_LABEL } from './booking-shared';
import { Warranty, coverageLabels } from './aftercare-shared';

@Component({
  selector: 'hc-coverage',
  imports: [RouterLink],
  templateUrl: './coverage.html',
  styleUrl: './coverage.css',
})
export class Coverage {
  readonly data = input.required<Warranty>();
  readonly admin = input(false);
  readonly labels = coverageLabels;
  readonly statuses = STATUS_LABEL;
  readonly when = stamp;
  date(value: string | null) { return value ? dayOf(value) : ''; }
}
