import { Component, inject, input, signal } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { Account, Area, HomeCareApi, Offering, message } from '../../core/api';

interface Shift { weekday: number; startMin: number; endMin: number; }
interface Leave { leaveDate: string; startMin: number; endMin: number; }
interface Rules { skills: string[]; areas: string[]; shifts: Shift[]; leaves: Leave[]; }
interface Technician extends Account { enabled: boolean; accepting: boolean; revision: number; }
interface Assignment { bookingId: string; startsAt: string; endsAt: string; }
interface Detail { profile: Technician; rules: Rules; assignments: Assignment[]; }

@Component({
  selector: 'hc-technicians',
  imports: [FormsModule],
  templateUrl: './technicians.html',
  styles: [':host { display: block; grid-column: 1 / -1; }'],
})
export class TechnicianEditor {
  readonly services = input.required<Offering[]>();
  readonly areas = input.required<Area[]>();
  private readonly api = inject(HomeCareApi);
  readonly team = signal<Technician[]>([]);
  readonly busy = signal(false);
  readonly error = signal('');
  readonly feedback = signal('');
  readonly assignments = signal<Assignment[]>([]);
  readonly days = ['Thứ hai', 'Thứ ba', 'Thứ tư', 'Thứ năm', 'Thứ sáu', 'Thứ bảy', 'Chủ nhật'];
  query = '';
  status = '';
  current: Technician | null = null;
  model = this.blank();
  rules: Rules = { skills: [], areas: [], shifts: [], leaves: [] };

  constructor() {
    void this.api.get<Technician[]>('/admin/technicians').then(rows => this.team.set(rows))
      .catch(e => this.error.set(message(e, 'Không tải được danh sách thợ.')));
  }
  get visible() {
    const term = this.query.trim().toLocaleLowerCase('vi');
    return this.team().filter(p => (!this.status || p.accepting === (this.status === 'yes')) &&
      [p.fullName, p.email, p.phone ?? ''].some(v => v.toLocaleLowerCase('vi').includes(term)));
  }
  private blank() { return { fullName: '', email: '', phone: '', password: '', enabled: true, accepting: true }; }
  reset() {
    this.current = null;
    this.model = this.blank();
    this.rules = { skills: [], areas: [], shifts: [], leaves: [] };
    this.assignments.set([]);
    this.error.set('');
  }
  async edit(id: string) {
    this.busy.set(true); this.error.set(''); this.feedback.set('');
    try {
      const { profile, rules, assignments } = await this.api.get<Detail>('/admin/technicians/' + id);
      this.current = profile;
      this.model = { ...this.blank(), fullName: profile.fullName, phone: profile.phone ?? '', email: profile.email,
        enabled: profile.enabled, accepting: profile.accepting };
      this.rules = rules;
      this.assignments.set(assignments);
    } catch (e) { this.error.set(message(e, 'Không mở được hồ sơ.')); }
    finally { this.busy.set(false); }
  }
  toggle(key: 'skills' | 'areas', id: string, checked: boolean) {
    this.rules[key] = checked ? [...this.rules[key], id] : this.rules[key].filter(v => v !== id);
  }
  time(min: number) {
    if (!Number.isFinite(min)) return '';
    return [Math.floor(min / 60) % 24, min % 60].map(v => String(v).padStart(2,'0')).join(':');
  }
  minutes(value: string, end = false) {
    if (!value) return NaN;
    const [h,m] = value.split(':').map(Number);
    return (end && h === 0 && m === 0) ? 1440 : 60*h+m;
  }
  async save(form: NgForm) {
    if (form.invalid || this.busy()) return;
    this.busy.set(true); this.error.set(''); this.feedback.set('');
    const { email, password, ...profile } = this.model;
    try {
      let saved: Technician;
      if (this.current) {
        const result = await this.api.mutate<Detail>('PUT', '/admin/technicians/' + this.current.id,
          { ...profile, rules: this.rules, revision: this.current.revision });
        saved = result.profile;
      } else {
        saved = await this.api.mutate<Technician>('POST','/admin/technicians', { ...profile, email, password, rules: this.rules });
      }
      this.team.update(rows => [...rows.filter(p => p.id !== saved.id), saved].sort((a,b) => a.fullName.localeCompare(b.fullName,'vi')));
      this.reset(); this.feedback.set('Đã lưu hồ sơ và lịch làm việc.');
    } catch (e) {
      this.error.set(message(e,'Không lưu được hồ sơ.'));
      if (e instanceof HttpErrorResponse && e.error?.code === 'ASSIGNMENT_CONFLICT') this.assignments.set(e.error.details);
    } finally { this.busy.set(false); }
  }
}
