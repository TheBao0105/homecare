import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Address, Category, HomeCareApi, Offering, message } from '../../core/api';

@Component({
  imports: [FormsModule, RouterLink, CurrencyPipe],
  template: `
    <section class="hero">
      <h1>Dịch vụ tại nhà</h1>
      <p>Tìm dịch vụ vệ sinh, sửa chữa và bảo trì. Xem trước giá và thời lượng để chọn lịch phù hợp.</p>
      <form class="search" (ngSubmit)="load()">
        <label>Tìm dịch vụ<input name="query" [(ngModel)]="query" maxlength="100" placeholder="Ví dụ: vệ sinh nhà"></label>
        <label>Nhóm dịch vụ<select name="category" [(ngModel)]="category">
          <option value="">Tất cả</option>
          @for (group of categories(); track group.code) { <option [value]="group.code">{{ group.name }}</option> }
        </select></label>
        <button class="button button-primary" type="submit" [disabled]="loading()">Tìm kiếm</button>
      </form>
    </section>
    @if (loading()) { <p class="notice" role="status">Đang tải dịch vụ…</p> }
    @else if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @else {
      <h2>Dịch vụ đang nhận đặt</h2>
      <div class="cards">
        @for (offer of offers(); track offer.id) {
          <article class="panel service-card">
            <span class="tag">{{ categoryName(offer.categoryCode) }}</span>
            <h3><a [routerLink]="['/dich-vu', offer.id]">{{ offer.name }}</a></h3>
            <p class="muted">{{ offer.description }}</p>
            <div class="card-facts"><strong>{{ offer.priceVnd | currency:'VND':'symbol':'1.0-0' }}</strong><span>{{ offer.durationMinutes }} phút</span></div>
            <a class="text-link" [routerLink]="['/dich-vu', offer.id]">Xem chi tiết <span aria-hidden="true">→</span></a>
          </article>
        } @empty { <p class="notice">Chưa có dịch vụ phù hợp.</p> }
      </div>
    }
  `,
})
export class CatalogPage {
  private readonly api = inject(HomeCareApi);
  readonly categories = signal<Category[]>([]);
  readonly offers = signal<Offering[]>([]);
  readonly loading = signal(false);
  readonly error = signal('');
  query = '';
  category = '';

  constructor() {
    void this.api.get<Category[]>('/categories').then(categories => this.categories.set(categories)).catch(() => {});
    void this.load();
  }

  categoryName(code: string) { return this.categories().find(category => category.code === code)?.name ?? code; }

  async load() {
    this.loading.set(true);
    this.error.set('');
    try {
      this.offers.set(await this.api.search(this.category, this.query.trim()));
    } catch (error) {
      this.error.set(message(error, 'Không tải được danh mục.'));
    } finally {
      this.loading.set(false);
    }
  }
}

@Component({
  imports: [RouterLink, CurrencyPipe],
  template: `
    <a class="text-link" routerLink="/dich-vu">← Danh mục dịch vụ</a>
    @if (offer(); as value) {
      <article class="panel detail">
        <h1>{{ value.name }}</h1><p>{{ value.description }}</p>
        <div class="card-facts"><strong>{{ value.priceVnd | currency:'VND':'symbol':'1.0-0' }}</strong><span>{{ value.durationMinutes }} phút</span></div>
        <a class="button button-primary" [routerLink]="['/dat-lich', value.id]">Chọn địa chỉ</a>
      </article>
    } @else if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @else { <p class="notice" role="status">Đang tải chi tiết…</p> }
  `,
})
export class ServicePage {
  readonly offer = signal<Offering | null>(null);
  readonly error = signal('');
  constructor() {
    const api = inject(HomeCareApi);
    const id = inject(ActivatedRoute).snapshot.paramMap.get('id');
    void api.get<Offering>('/services/' + id).then(value => this.offer.set(value))
      .catch(error => this.error.set(message(error, 'Không tìm thấy dịch vụ.')));
  }
}

@Component({
  imports: [RouterLink, FormsModule, CurrencyPipe],
  template: `
    <a class="text-link" routerLink="/dich-vu">← Danh mục dịch vụ</a>
    <section class="panel detail">
      <h1>Chuẩn bị đặt dịch vụ</h1>
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      @if (offer(); as value) {
        <h2>{{ value.name }}</h2>
        <div class="card-facts"><strong>{{ value.priceVnd | currency:'VND':'symbol':'1.0-0' }}</strong><span>{{ value.durationMinutes }} phút</span></div>
        @if (addresses().length) {
          <label>Địa chỉ phục vụ<select [(ngModel)]="selected">
            @for (address of addresses(); track address.id) {
              <option [value]="address.id">{{ address.label }} · {{ address.streetAddress }} · {{ address.areaName }}</option>
            }
          </select></label>
          <p class="notice">Bước chọn ngày giờ và gửi yêu cầu sẽ có khi nhóm tích hợp chức năng đặt lịch.</p>
        } @else {
          <p class="notice">Bạn cần một địa chỉ trong khu vực HomeCare phục vụ.</p>
          <a class="button button-primary" routerLink="/tai-khoan" [queryParams]="{service: value.id}">Thêm địa chỉ</a>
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
  constructor() {
    const api = inject(HomeCareApi);
    const id = inject(ActivatedRoute).snapshot.paramMap.get('id');
    void Promise.all([api.get<Offering>('/services/' + id), api.get<Address[]>('/account/addresses')])
      .then(([offer, addresses]) => {
        const available = addresses.filter(address => address.serviceable);
        this.addresses.set(available);
        this.selected = available[0]?.id ?? '';
        this.offer.set(offer);
      }).catch(error => this.error.set(message(error, 'Không thể chuẩn bị đặt lịch.')));
  }
}
