import { CurrencyPipe } from '@angular/common';
import { Component, input } from '@angular/core';
import { Offering } from '../../core/api';

@Component({
  selector: 'hc-service-facts',
  imports: [CurrencyPipe],
  templateUrl: './service-facts.html',
  styleUrl: './service-facts.css',
})
export class ServiceFacts {
  readonly offer = input.required<Offering>();
}
