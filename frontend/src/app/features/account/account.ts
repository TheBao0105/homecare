import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Account, Address, AddressInput, Area, HomeCareApi, Role, Session, message } from '../../core/api';
import { ChangePassword } from './change-password';

@Component({
  imports: [FormsModule, RouterLink, ChangePassword],
  template: `
    @if (session.user()?.mustChangePassword) {
      <section class="auth-panel panel">
        <h1>Đặt mật khẩu cá nhân</h1>
        <p class="muted">{{ session.user()?.email }}</p>
        <p>Đây là lần đăng nhập đầu tiên. Hãy thay mật khẩu được cấp để sử dụng tài khoản.</p>
        <hc-change-password />
      </section>
    } @else {
    <h1>Tài khoản của tôi</h1>
    @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
    @if (feedback()) { <p class="notice success" role="status">{{ feedback() }}</p> }
    @if (returnService) { <a class="text-link" [routerLink]="['/dat-lich', returnService]">Quay lại dịch vụ đang chọn →</a> }
    <div class="account-layout" [class.prioritize-address]="returnService">
      <section class="panel editor profile">
        <h2>Hồ sơ</h2>
        @if (session.user(); as user) {
          <p class="muted">{{ roleNames[user.role] }} · {{ user.email }}</p>
        }
        <form #profileForm="ngForm" (ngSubmit)="saveProfile(profileForm)">
          <label>Họ tên<input name="profileName" maxlength="120" autocomplete="name" [(ngModel)]="profile.fullName" required></label>
          <label>Số điện thoại<input name="profilePhone" type="tel" maxlength="20" autocomplete="tel" [(ngModel)]="profile.phone"></label>
          <button type="submit" class="button button-primary" [disabled]="profileForm.invalid || busy()">Lưu hồ sơ</button>
        </form>
        <hc-change-password />
      </section>
      @if (session.user()?.role === 'TECHNICIAN') {
        <section class="panel editor"><h2>Công việc được giao</h2>
          @if (loading()) { <p role="status">Đang tải lịch…</p> }
          @else {
            <ul class="items">@for (a of assignments(); track a.bookingId) {
              <li><div><strong>Đơn {{a.bookingId}}</strong><p>{{a.startsAt.replace('T',' ')}} – {{a.endsAt.replace('T',' ')}}</p></div></li>
            } @empty { <li>Chưa có công việc đang hoặc sắp thực hiện.</li> }</ul>
          }
        </section>
      }
      @if (session.user()?.role === 'CUSTOMER') {
        <section class="panel editor">
          <h2>Địa chỉ của tôi</h2>
          @if (loading()) { <p class="notice" role="status">Đang tải địa chỉ…</p> }
          <ul class="items">
            @for (address of addresses(); track address.id) {
              <li>
                <div>
                  <strong>{{ address.label }}</strong>
                  <p>{{ address.streetAddress }} · {{ address.areaName }}</p>
                  @if (!address.serviceable) { <small>Khu vực hiện tạm ngừng phục vụ.</small> }
                </div>
                <div class="actions">
                  <button type="button" class="button button-outline" [disabled]="busy()" (click)="edit(address); areaInput.focus()">Sửa</button>
                  @if (confirmArchive() === address.id) {
                    <button type="button" class="button button-danger" [disabled]="busy()" (click)="archive(address.id)">Xác nhận xóa</button>
                    <button type="button" class="button button-outline" [disabled]="busy()" (click)="confirmArchive.set(null)">Hủy</button>
                  } @else {
                    <button type="button" class="button button-outline" [disabled]="busy()" (click)="confirmArchive.set(address.id)">Xóa</button>
                  }
                </div>
              </li>
            } @empty { @if (!loading()) { <li>Chưa có địa chỉ đã lưu.</li> } }
          </ul>
          <h3>{{ editing() ? 'Sửa địa chỉ' : 'Thêm địa chỉ' }}</h3>
          @if (!loading() && !areas().length) { <p class="notice">HomeCare hiện chưa có khu vực mở nhận dịch vụ.</p> }
          <form #addressForm="ngForm" (ngSubmit)="saveAddress(addressForm)">
            <label>Khu vực phục vụ<select #areaInput name="area" [(ngModel)]="address.areaId" required>
              <option value="">Chọn khu vực</option>
              @for (area of areas(); track area.id) { <option [value]="area.id">{{ area.name }}{{ area.active ? '' : ' · Ngoài vùng đang phục vụ' }}</option> }
            </select></label>
            <label>Tên gợi nhớ<input name="label" placeholder="Nhà, văn phòng..." [(ngModel)]="address.label" maxlength="60" required></label>
            <label>Số nhà và đường<textarea name="street" rows="2" autocomplete="street-address"
              [(ngModel)]="address.streetAddress" maxlength="250" required></textarea></label>
            <div class="actions">
              <button type="submit" class="button button-gold" [disabled]="addressForm.invalid || !areas().length || busy()">Lưu địa chỉ</button>
              @if (editing()) { <button type="button" class="button button-outline" (click)="resetAddress()">Hủy sửa</button> }
            </div>
          </form>
        </section>
      }
    </div>
    }
  `,
})
export class AccountPage {
  readonly session = inject(Session);
  readonly roleNames: Record<Role, string> = {
    ADMIN: 'Quản trị viên', CUSTOMER: 'Khách hàng', TECHNICIAN: 'Kỹ thuật viên',
  };
  private readonly api = inject(HomeCareApi);
  private readonly router = inject(Router);
  readonly returnService = this.session.user()?.role === 'CUSTOMER'
    ? inject(ActivatedRoute).snapshot.queryParamMap.get('service') : null;
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly addresses = signal<Address[]>([]);
  readonly areas = signal<Area[]>([]);
  readonly editing = signal<string | null>(null);
  readonly confirmArchive = signal<string | null>(null);
  profile = { fullName: this.session.user()?.fullName ?? '', phone: this.session.user()?.phone ?? '' };
  address: AddressInput = { areaId: '', label: '', streetAddress: '' };

  readonly assignments = signal<{bookingId: string; startsAt: string; endsAt: string}[]>([]);

  constructor() {
    if (this.session.user()?.mustChangePassword) return;
    if (this.session.user()?.role === 'CUSTOMER') void this.loadAddresses();
    if (this.session.user()?.role === 'TECHNICIAN') {
      this.loading.set(true);
      void this.api.get<{bookingId:string; startsAt:string; endsAt:string}[]>('/account/assignments')
        .then(items => this.assignments.set(items)).catch(e => this.error.set(message(e,'Không tải được lịch.')))
        .finally(() => this.loading.set(false));
    }
  }

  edit(address: Address) {
    this.editing.set(address.id);
    this.address = { areaId: address.areaId, label: address.label, streetAddress: address.streetAddress };
  }

  resetAddress() {
    this.editing.set(null);
    this.address = { areaId: '', label: '', streetAddress: '' };
  }

  async saveProfile(form: NgForm) {
    if (form.invalid || this.busy()) return;
    await this.run(async () => {
      this.session.user.set(await this.api.mutate<Account>('PUT', '/account/profile', this.profile));
      this.feedback.set('Đã lưu hồ sơ.');
    });
  }

  async saveAddress(form: NgForm) {
    if (form.invalid || this.busy()) return;
    await this.run(async () => {
      const id = this.editing();
      const result = await this.api.mutate<Address>(id ? 'PUT' : 'POST', '/account/addresses' + (id ? '/' + id : ''), this.address);
      this.addresses.update(items => [...items.filter(item => item.id !== result.id), result].sort((a, b) => a.label.localeCompare(b.label, 'vi')));
      this.resetAddress();
      this.feedback.set('Đã lưu địa chỉ.');
      if (this.returnService) await this.router.navigate(['/dat-lich', this.returnService], {queryParams: {address: result.id}});
    });
  }

  async archive(id: string) {
    if (this.busy()) return;
    await this.run(async () => {
      await this.api.mutate<void>('DELETE', '/account/addresses/' + id);
      this.addresses.update(items => items.filter(item => item.id !== id));
      if (this.editing() === id) this.resetAddress();
      this.confirmArchive.set(null);
      this.feedback.set('Đã xóa địa chỉ khỏi danh sách.');
    });
  }

  private async loadAddresses() {
    this.loading.set(true);
    try {
      const [addresses, areas] = await Promise.all([this.api.get<Address[]>('/account/addresses'), this.api.get<Area[]>('/account/addresses/areas')]);
      this.addresses.set(addresses);
      this.areas.set(areas);
    } catch (error) {
      this.error.set(message(error, 'Không tải được địa chỉ.'));
    } finally {
      this.loading.set(false);
    }
  }

  private async run(action: () => Promise<void>) {
    this.error.set('');
    this.feedback.set('');
    this.busy.set(true);
    try {
      await action();
    } catch (error) {
      this.error.set(message(error, 'Không lưu được thay đổi.'));
    } finally {
      this.busy.set(false);
    }
  }
}
