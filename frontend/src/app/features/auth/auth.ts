import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { HomeCareApi, Registration, Session, message } from '../../core/api';

@Component({
  imports: [FormsModule, RouterLink],
  template: `
    <section class="auth-panel panel">
      <h1>{{ registering ? 'Tạo tài khoản' : 'Đăng nhập' }}</h1>
      @if (error()) { <p class="notice error" role="alert">{{ error() }}</p> }
      <form #form="ngForm" (ngSubmit)="submit(form)">
        @if (registering) {
          <label>Họ tên<input name="fullName" autocomplete="name" [(ngModel)]="model.fullName" maxlength="120" required></label>
          <label>Số điện thoại <small>(tùy chọn)</small>
            <input name="phone" type="tel" autocomplete="tel" maxlength="20" [(ngModel)]="model.phone">
          </label>
        }
        <label>Email<input name="email" type="email" autocomplete="email" [(ngModel)]="model.email" maxlength="254" required email></label>
        <label>Mật khẩu
          <input name="password" type="password" [autocomplete]="registering ? 'new-password' : 'current-password'"
                 [(ngModel)]="model.password" [minlength]="registering ? 10 : 1" maxlength="72" required>
          @if (registering) { <small>Ít nhất 10 ký tự.</small> }
        </label>
        <button class="button button-primary" type="submit" [disabled]="form.invalid || busy()">
          {{ registering ? 'Đăng ký' : 'Đăng nhập' }}
        </button>
      </form>
      <p class="auth-link">
        <a [routerLink]="registering ? '/dang-nhap' : '/dang-ky'" [queryParams]="{next: next}">
          {{ registering ? 'Đã có tài khoản? Đăng nhập' : 'Chưa có tài khoản? Đăng ký' }}
        </a>
      </p>
    </section>
  `,
})
export class AuthPage {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly api = inject(HomeCareApi);
  private readonly session = inject(Session);
  readonly registering = this.route.snapshot.data['register'] === true;
  readonly next = this.route.snapshot.queryParamMap.get('next');
  readonly busy = signal(false);
  readonly error = signal('');
  model: Registration = { fullName: '', phone: '', email: '', password: '' };

  async submit(form: NgForm) {
    if (form.invalid || this.busy()) return;
    this.error.set('');
    this.busy.set(true);
    try {
      const email = this.model.email.trim();
      if (this.registering) await this.api.mutate('POST', '/auth/register', { ...this.model, email });
      const user = await this.session.login(email, this.model.password);
      const fallback = user?.role === 'ADMIN' ? '/quan-tri' : user?.role === 'TECHNICIAN' ? '/tai-khoan' : '/dich-vu';
      const next = this.next?.startsWith('/') && !this.next.startsWith('//') && !this.next.includes('\\') ? this.next : fallback;
      await this.router.navigateByUrl(next);
    } catch (error) {
      this.error.set(message(error, 'Không thể hoàn tất yêu cầu.'));
    } finally {
      this.busy.set(false);
    }
  }
}
