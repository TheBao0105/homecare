import { Component, ElementRef, inject, input, linkedSignal, model, output, signal, viewChild } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { Address, AddressInput, Area, HomeCareApi, message } from '../../core/api';

@Component({
  selector: 'hc-address-form',
  imports: [FormsModule],
  templateUrl: './address-form.html',
  styleUrl: './address-form.css',
})
export class AddressForm {
  private readonly api = inject(HomeCareApi);
  private readonly areaInput = viewChild<ElementRef<HTMLSelectElement>>('areaInput');
  readonly existing = input<Address | null>(null);
  readonly booking = input(false);
  readonly busy = model(false);
  readonly saved = output<Address>();
  readonly cancelled = output<void>();
  readonly areas = signal<Area[]>([]);
  readonly loading = signal(false);
  readonly error = signal('');
  readonly draft = linkedSignal<AddressInput>(() => {
    const address = this.existing();
    return address
      ? { areaId: address.areaId, label: address.label, streetAddress: address.streetAddress }
      : this.blank();
  });

  ngOnInit() {
    void this.loadAreas();
  }

  focus() {
    this.error.set('');
    this.areaInput()?.nativeElement.focus();
  }

  private blank(): AddressInput {
    const areas = this.areas();
    return {
      areaId: this.booking() && areas.length === 1 ? areas[0].id : '',
      label: this.booking() ? 'Nhà' : '',
      streetAddress: '',
    };
  }

  async loadAreas() {
    this.loading.set(true);
    this.error.set('');
    try {
      // A new booking can only use an active area. Profiles may also contain inactive areas.
      this.areas.set(await this.api.get<Area[]>(this.booking() ? '/areas' : '/account/addresses/areas'));
    } catch (error) {
      this.error.set(message(error, 'Không tải được khu vực phục vụ.'));
    } finally {
      this.loading.set(false);
    }
  }

  async save(form: NgForm) {
    const draft = this.draft();
    if (this.busy() || form.invalid || !draft.label.trim() || !draft.streetAddress.trim() ||
        !this.areas().some(a => a.id === draft.areaId && (!this.booking() || a.active))) return;
    this.busy.set(true);
    this.error.set('');
    try {
      const id = this.existing()?.id;
      const address = await this.api.mutate<Address>(id ? 'PUT' : 'POST',
        '/account/addresses' + (id ? '/' + id : ''), draft);
      if (this.booking() && !address.serviceable) {
        await this.loadAreas();
        this.error.set('Địa chỉ đã lưu nhưng khu vực vừa ngừng phục vụ. Hãy chọn khu vực khác.');
        return;
      }
      this.draft.set(this.blank());
      this.saved.emit(address);
    } catch (error) {
      this.error.set(message(error, 'Không lưu được địa chỉ.'));
    } finally {
      this.busy.set(false);
    }
  }
}
