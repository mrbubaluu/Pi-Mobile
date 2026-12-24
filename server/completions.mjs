import { randomUUID } from 'node:crypto';
import { readFileSync, renameSync, writeFileSync } from 'node:fs';
import { stripVTControlCharacters } from 'node:util';

const lifetime = 24 * 60 * 60 * 1000;
const preview = (text, length) => stripVTControlCharacters(String(text ?? ''))
  .replace(/\s+/gu, ' ').replace(/[\p{Cc}\p{Cf}]/gu, '').trim().slice(0, length);

export class CompletionLog {
  constructor(file) {
    this.file = file;
    try {
      const data = JSON.parse(readFileSync(file, 'utf8'));
      if (!data || typeof data.epoch !== 'string' || !Number.isSafeInteger(data.seq) || !Array.isArray(data.items)) throw Error();
      this.data = data;
    } catch { this.data = { epoch: randomUUID(), seq: 0, items: [] }; }
  }
  get cursor() { return `${this.data.epoch}:${this.data.seq}`; }
  append(session, result) {
    const { id, project, title } = session;
    const at = Date.now();
    this.data.items = this.data.items.filter(item => item.at > at - lifetime).slice(-127);
    this.data.items.push({ seq: ++this.data.seq, at, id, project, title: preview(title, 100),
      text: preview(result.text, 240), status: result.status });
    this.save();
  }
  prune() {
    const items = this.data.items.filter(item => item.at > Date.now() - lifetime);
    if (items.length === this.data.items.length) return;
    this.data.items = items;
    this.save();
  }
  save() {
    try {
      writeFileSync(this.file + '.tmp', JSON.stringify(this.data), { mode: 0o600 });
      renameSync(this.file + '.tmp', this.file);
    } catch (e) { console.warn('No se pudo guardar el registro de avisos:', e.code); }
  }
  since(cursor) {
    const [epoch, serial] = cursor.split(':');
    const after = epoch === this.data.epoch ? Number(serial) : 0;
    const items = this.data.items.filter(item => item.seq > after && item.at > Date.now() - lifetime);
    return { cursor: this.cursor, items };
  }
}
