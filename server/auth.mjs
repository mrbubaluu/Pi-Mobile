import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import { existsSync, readFileSync, writeFileSync, renameSync, rmSync } from 'node:fs';
import { join } from 'node:path';

const digest = value => createHash('sha256').update(value).digest('hex');
const matches = (hash, value) => timingSafeEqual(Buffer.from(hash), Buffer.from(digest(value)));

export class Access {
  constructor(dir) {
    this.pairing = join(dir, 'pair.json');
    this.devices = join(dir, 'devices.json');
  }
  save(file, value) {
    writeFileSync(file + '.tmp', JSON.stringify(value), { mode: 0o600 });
    renameSync(file + '.tmp', file);
  }
  issue() {
    const code = String(randomInt(100_000_000)).padStart(8, '0');
    this.save(this.pairing, { hash: digest(code), expiry: Date.now() + 600_000, attempts: 5 });
    return code;
  }
  list() {
    return existsSync(this.devices) ? JSON.parse(readFileSync(this.devices)) : [];
  }
  authenticate({ code, token, deviceName }) {
    if (typeof token === 'string' && this.list().some(d => matches(d.hash, token))) return {};
    if (!existsSync(this.pairing) || !/^\d{8}$/.test(code) || typeof code !== 'string') return;
    const pair = JSON.parse(readFileSync(this.pairing));
    if (pair.expiry <= Date.now() || !pair.attempts) return;
    if (!matches(pair.hash, code)) {
      pair.attempts--;
      this.save(this.pairing, pair);
      return;
    }
    rmSync(this.pairing);
    const secret = randomBytes(32).toString('base64url');
    const name=typeof deviceName==='string' ? deviceName.replace(/[\p{Cc}\p{Cf}]/gu,'').trim().slice(0,60) : '';
    this.save(this.devices, [...this.list(), { hash: digest(secret), created: Date.now(),name }]);
    return { token: secret };
  }
  revoke(id) {
    if(id) {
      const all=this.list();
      const keep=all.filter(d=>d.hash.slice(0,12)!==id);
      if(keep.length!==all.length-1) throw Error('Identificador de dispositivo no válido');
      this.save(this.devices,keep);
      return;
    }
    for (const file of [this.pairing, this.devices]) rmSync(file, {force:true});
  }
}
