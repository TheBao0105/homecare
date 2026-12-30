import { Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { HomeCareApi, Offering, Session, message } from '../../core/api';
import { ServiceFacts } from './service-facts';

@Component({
  imports: [RouterLink, ServiceFacts],
  templateUrl: './service.html',
  styleUrl: './service.css',
})
export class ServicePage {
  readonly session = inject(Session);
  readonly offer = signal<Offering | null>(null);
  readonly error = signal('');
  constructor() {
    const api = inject(HomeCareApi);
    let request = 0;
    inject(ActivatedRoute).paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      const current = ++request;
      this.offer.set(null);
      this.error.set('');
      void api.get<Offering>('/services/' + params.get('id')).then(value => {
        if (current === request) this.offer.set(value);
      }).catch(error => {
        if (current === request) this.error.set(message(error, 'Không tìm thấy dịch vụ.'));
      });
    });
  }
}
