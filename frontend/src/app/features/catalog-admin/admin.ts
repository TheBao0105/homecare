import { CurrencyPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import {
  Account,
  Area,
  AreaInput,
  Category,
  HomeCareApi,
  Offering,
  Registration,
  ServiceInput,
  message,
} from '../../core/api';

@Component({
  imports: [CurrencyPipe, FormsModule],
  templateUrl: './admin.html',
})
export class AdminPage {
  private readonly api = inject(HomeCareApi);
  readonly section = signal<'services' | 'areas' | 'technicians'>('services');
  readonly categories = signal<Category[]>([]);
  readonly services = signal<Offering[]>([]);
  readonly areas = signal<Area[]>([]);
  readonly technicians = signal<Account[]>([]);
  readonly busy = signal(false);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly serviceId = signal<string | null>(null);
  readonly areaId = signal<string | null>(null);
  service: ServiceInput = this.emptyService();
  area: AreaInput = { name: '', active: true };
  technician: Registration = { fullName: '', phone: '', email: '', password: '' };

  constructor() {
    void this.load();
  }

  select(section: 'services' | 'areas' | 'technicians') {
    this.section.set(section);
    this.feedback.set('');
    this.error.set('');
  }

  editService(service: Offering) {
    this.serviceId.set(service.id);
    this.service = { ...service };
  }

  clearService() {
    this.serviceId.set(null);
    this.service = this.emptyService();
  }

  editArea(area: Area) {
    this.areaId.set(area.id);
    this.area = { ...area };
  }

  clearArea() {
    this.areaId.set(null);
    this.area = { name: '', active: true };
  }

  saveService(form: NgForm) {
    return this.run(form, async () => {
      const id = this.serviceId();
      const saved = await this.api.mutate<Offering>(
        id ? 'PUT' : 'POST',
        '/admin/services' + (id ? '/' + id : ''),
        this.service,
      );
      this.services.update((items) => this.replace(items, saved));
      this.clearService();
      this.feedback.set('Đã lưu dịch vụ.');
    });
  }

  saveArea(form: NgForm) {
    return this.run(form, async () => {
      const id = this.areaId();
      const saved = await this.api.mutate<Area>(
        id ? 'PUT' : 'POST',
        '/admin/areas' + (id ? '/' + id : ''),
        this.area,
      );
      this.areas.update((items) => this.replace(items, saved));
      this.clearArea();
      this.feedback.set('Đã lưu khu vực.');
    });
  }

  createTechnician(form: NgForm) {
    return this.run(form, async () => {
      const saved = await this.api.mutate<Account>('POST', '/admin/technicians', this.technician);
      this.technicians.update((items) => [...items, saved]);
      this.technician = { fullName: '', phone: '', email: '', password: '' };
      this.feedback.set('Đã cấp tài khoản kỹ thuật viên.');
    });
  }

  private emptyService(): ServiceInput {
    return {
      categoryCode: '',
      name: '',
      description: '',
      priceVnd: 0,
      durationMinutes: 60,
      active: true,
    };
  }

  private replace<T extends { id: string; name: string }>(items: T[], saved: T) {
    return [...items.filter((item) => item.id !== saved.id), saved].sort((a, b) =>
      a.name.localeCompare(b.name, 'vi'),
    );
  }

  private async load() {
    try {
      const [categories, services, areas, technicians] = await Promise.all([
        this.api.get<Category[]>('/categories'),
        this.api.get<Offering[]>('/admin/services'),
        this.api.get<Area[]>('/admin/areas'),
        this.api.get<Account[]>('/admin/technicians'),
      ]);
      this.categories.set(categories);
      this.services.set(services);
      this.areas.set(areas);
      this.technicians.set(technicians);
    } catch (error) {
      this.error.set(message(error, 'Không tải được dữ liệu quản trị.'));
    } finally {
      this.loading.set(false);
    }
  }

  private async run(form: NgForm, action: () => Promise<void>) {
    if (form.invalid || this.busy()) return;
    this.busy.set(true);
    this.error.set('');
    this.feedback.set('');
    try {
      await action();
    } catch (error) {
      this.error.set(message(error, 'Không lưu được thay đổi.'));
    } finally {
      this.busy.set(false);
    }
  }
}
