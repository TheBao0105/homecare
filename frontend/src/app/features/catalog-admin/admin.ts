import { CurrencyPipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import {
  Area,
  AreaInput,
  Category,
  HomeCareApi,
  Offering,
  ServiceInput,
  message,
} from '../../core/api';

import { TechnicianEditor } from './technicians';
import { CustomerList } from './customers';

type AdminSection = 'services' | 'areas' | 'technicians' | 'customers';

@Component({
  imports: [CurrencyPipe, FormsModule, TechnicianEditor, CustomerList],
  templateUrl: './admin.html',
  styleUrl: './admin.css',
})
export class AdminPage {
  private readonly api = inject(HomeCareApi);
  readonly section = signal<AdminSection>('services');
  readonly categories = signal<Category[]>([]);
  readonly services = signal<Offering[]>([]);
  readonly areas = signal<Area[]>([]);
  readonly busy = signal(false);
  readonly loading = signal(true);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly serviceId = signal<string | null>(null);
  readonly areaId = signal<string | null>(null);
  service: ServiceInput = this.emptyService();
  area: AreaInput = { name: '', active: true };

  constructor() {
    void this.load();
  }

  select(section: AdminSection) {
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

  private emptyService(): ServiceInput {
    return {
      categoryCode: '',
      name: '',
      description: '',
      priceVnd: 0,
      unit: 'lượt',
      durationMinutes: 60,
      requiresQuote: false, repairMinutes: 90, requiresPhotos: false, autoAssign: true,
      warrantyDays: 0, warrantyScope: '',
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
      const [categories, services, areas] = await Promise.all([
        this.api.get<Category[]>('/categories'),
        this.api.get<Offering[]>('/admin/services'),
        this.api.get<Area[]>('/admin/areas'),
      ]);
      this.categories.set(categories);
      this.services.set(services);
      this.areas.set(areas);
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
      if (error instanceof HttpErrorResponse && error.status === 409 && this.section() === 'services') {
        // Keep the unsaved form intact, but refresh the list used by the Edit button.
        await this.load();
      }
      this.error.set(message(error, 'Không lưu được thay đổi.'));
    } finally {
      this.busy.set(false);
    }
  }
}
