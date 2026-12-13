import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Session, message } from './core/api';

@Component({
  selector: 'app-root', imports: [RouterLink, RouterLinkActive, RouterOutlet],
  templateUrl: './app.html',
})
export class App {
  readonly session = inject(Session);
  readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  readonly error = signal('');
  readonly leaving = signal(false);

  constructor() {
    void this.session.refresh().catch(() => {});
  }

  async logout() {
    if (this.leaving()) return;
    this.leaving.set(true);
    this.error.set('');
    try {
      await this.session.logout();
      await this.router.navigateByUrl('/dich-vu');
    } catch (error) {
      this.error.set(message(error, 'Không thể đăng xuất.'));
    } finally {
      this.leaving.set(false);
    }
  }
}
