import { HttpErrorResponse } from '@angular/common/http';
import { CurrencyPipe } from '@angular/common';
import { Component, DestroyRef, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Address, BookingHandoff, Category, HomeCareApi, Offering, Session, message } from '../../core/api';

@Component({
  selector: 'hc-service-facts',
  imports: [CurrencyPipe],
  template: `
    <span class="price"><strong>{{ offer().priceVnd | currency:'VND':'symbol':'1.0-0' }}</strong> / {{ offer().unit }}</span>
    <span class="duration"><svg class="icon" aria-hidden="true"><use href="icons.svg#clock"/></svg>{{ offer().durationMinutes }} phút</span>
  `,
})
export class ServiceFacts {
  readonly offer = input.required<Offering>();
}

@Component({
  imports: [FormsModule, RouterLink, ServiceFacts],
  templateUrl: './catalog.html',
  styleUrl: './catalog.css',
})
export class CatalogPage {
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly categories = signal<Category[]>([]);
  readonly offers = signal<Offering[]>([]);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly expanded = signal(false);
  readonly previewCount = 3;
  readonly icons = new Set(['cleaning', 'maintenance', 'repair']);
  query = '';
  category = '';
  private term = '';
  private request = 0;

  constructor() {
    void this.api.get<Category[]>('/categories').then(rows => this.categories.set(rows)).catch(() => {});
    inject(ActivatedRoute).queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.category = params.get('category') ?? '';
      this.term = this.query = params.get('q') ?? '';
      this.expanded.set(params.get('all') === '1');
      void this.load();
    });
  }

  categoryName(code: string) {
    return this.categories().find(category => category.code === code)?.name ?? code;
  }

  clearIfEmpty(value: string) {
    if (!value && this.term) this.search(this.category, '');
  }

  search(category = this.category, query = this.query.trim()) {
    if (category === this.category && query === this.term) {
      void this.load();
      return;
    }
    void this.router.navigate(['/dich-vu'], {
      queryParams: { category: category || null, q: query || null }, replaceUrl: true,
    });
  }

  async load() {
    const current = ++this.request;
    this.loading.set(true);
    this.error.set('');
    try {
      const rows = await this.api.search(this.category, this.term);
      if (current === this.request) this.offers.set(rows);
    } catch (error) {
      if (current === this.request) this.error.set(message(error, 'Không tải được danh mục.'));
    } finally {
      if (current === this.request) this.loading.set(false);
    }
  }
}

@Component({
  imports: [RouterLink, ServiceFacts],
  template: `
    <a class="text-link" routerLink="/dich-vu" queryParamsHandling="preserve">← Danh mục dịch vụ</a>
    @if (offer(); as value) {
      <article class="panel detail">
        <h1>{{ value.name }}</h1><p class="muted">{{ value.description }}</p>
        <hc-service-facts [offer]="value" />
        @if (!session.user() || session.user()?.role === 'CUSTOMER') {
          <a class="button button-gold" [routerLink]="['/dat-lich', value.id]">
            {{ session.user() ? 'Chọn địa chỉ' : 'Đăng nhập để chọn địa chỉ' }}
          </a>
        }
      </article>
    } @else if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @else { <p class="notice" role="status">Đang tải chi tiết…</p> }
  `,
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

@Component({
  imports: [RouterLink, FormsModule, ServiceFacts],
  template: `
    <a class="text-link" routerLink="/dich-vu">← Danh mục dịch vụ</a>
    <section class="panel detail">
      <h1>{{ confirmed() ? 'Dịch vụ đã chọn' : 'Chọn địa chỉ' }}</h1>
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      @if (offer(); as value) {
        <h2>{{ value.name }}</h2>
        <hc-service-facts [offer]="value" />
        @if (confirmed(); as snapshot) {
          <p class="notice success" role="status">Đã xác nhận địa chỉ {{snapshot.address.streetAddress}} · {{snapshot.address.areaName}}.</p>
          <p>Bạn mới xác nhận dịch vụ và địa chỉ. Chưa có lịch hẹn hay đơn hàng nào được tạo.</p>
          <button class="button button-outline" (click)="confirmed.set(null)">Chọn lại địa chỉ</button>
        } @else {
          @if (addresses().length) {
            <fieldset class="addresses" [disabled]="busy()">
              <legend>Địa chỉ phục vụ</legend>
              @for (address of addresses(); track address.id) {
                <label class="address-choice">
                  <input type="radio" name="address" [value]="address.id" [(ngModel)]="selected">
                  <span>{{ address.label }}
                    <small>{{address.streetAddress}} · {{address.areaName}}</small>
                    @if (!address.serviceable) { <small>Ngoài vùng phục vụ</small> }
                  </span>
                </label>
              }
            </fieldset>
            @if (!isCovered) { <p class="notice">Địa chỉ này ngoài vùng phục vụ. Vui lòng chọn địa chỉ khác.</p> }
          } @else { <p class="notice">Hãy thêm địa chỉ để tiếp tục.</p> }
          <div class="actions">
            @if (addresses().length) {
              <button class="button button-gold" (click)="confirm()" [disabled]="busy() || !isCovered">
                {{ busy() ? 'Đang xác nhận…' : 'Xác nhận lựa chọn' }}
              </button>
            }
            <a class="button" [class.button-outline]="addresses().length" [class.button-gold]="!addresses().length"
               routerLink="/tai-khoan" [queryParams]="{service: value.id}">Thêm địa chỉ</a>
          </div>
        }
      } @else if (!error()) { <p class="notice" role="status">Đang tải dịch vụ và địa chỉ…</p> }
    </section>
  `,
})
export class PrepareBookingPage {
  readonly offer = signal<Offering | null>(null);
  readonly addresses = signal<Address[]>([]);
  readonly error = signal('');
  selected = '';
  readonly confirmed = signal<BookingHandoff | null>(null);
  readonly busy = signal(false);
  private readonly api = inject(HomeCareApi);
  private selectionVersion = 0;
  get isCovered() { return this.addresses().some(a => a.id === this.selected && a.serviceable); }

  async confirm() {
    const service = this.offer();
    if (!service || !this.isCovered || this.busy()) return;
    const version = this.selectionVersion;
    this.busy.set(true);
    this.error.set('');
    try {
      const result = await this.api.mutate<BookingHandoff>('POST', '/account/booking-selection',
        { serviceId: service.id, revision: service.revision, addressId: this.selected });
      if (version !== this.selectionVersion) return;
      this.confirmed.set(result);
      if (result.bookingPath) {
        const params = new URLSearchParams({serviceId: result.service.id, addressId: result.address.id, revision: String(result.service.revision)});
        window.location.assign(result.bookingPath + "?" + params);
      }
    } catch (e) {
      if (version !== this.selectionVersion) return;
      this.error.set(message(e, 'Không xác nhận được lựa chọn.'));
      if (e instanceof HttpErrorResponse && e.error?.service) this.offer.set(e.error.service);
      if (e instanceof HttpErrorResponse && e.status === 404) {
        const updated = await this.api.get<Offering>('/services/' + service.id).catch(() => null);
        if (version !== this.selectionVersion) return;
        this.offer.set(updated);
      }
      const addresses = await this.api.get<Address[]>('/account/addresses').catch(() => []);
      if (version === this.selectionVersion) this.addresses.set(addresses);
    } finally {
      if (version === this.selectionVersion) this.busy.set(false);
    }
  }

  constructor() {
    const route = inject(ActivatedRoute);
    inject(DestroyRef).onDestroy(() => this.selectionVersion++);
    route.paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      void this.load(params.get('id')!, route.snapshot.queryParamMap.get('address'));
    });
  }

  private async load(id: string, previous: string | null) {
    const version = ++this.selectionVersion;
    this.offer.set(null);
    this.confirmed.set(null);
    this.error.set('');
    this.busy.set(false);
    this.addresses.set([]);
    this.selected = '';
    try {
      const [offer, addresses] = await Promise.all([
        this.api.get<Offering>('/services/' + id), this.api.get<Address[]>('/account/addresses'),
      ]);
      if (version !== this.selectionVersion) return;
      this.addresses.set(addresses);
      this.selected = addresses.find(a => a.id === previous)?.id ?? addresses.find(a => a.serviceable)?.id ?? addresses[0]?.id ?? '';
      this.offer.set(offer);
    } catch (error) {
      if (version === this.selectionVersion) this.error.set(message(error, 'Không thể chuẩn bị đặt lịch.'));
    }
  }
}
