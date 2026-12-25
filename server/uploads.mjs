import { randomUUID } from 'node:crypto';
import { createWriteStream, lstatSync, mkdirSync, readdirSync, renameSync, unlinkSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { uuid } from './catalog.mjs';

export const maxFileBytes = 20 * 1024 * 1024;
const maxTotal = 512 * 1024 * 1024;
const maxEntries = 2000;
const retentionMs = 7 * 86400000;
const storedName = /^([a-f0-9-]{36})_([a-f0-9]{64})_([a-f0-9-]{36})_([a-zA-Z0-9_. -]{1,80})$/;

function safeName(name) {
  return (name ?? '').split(/[\\/]/).at(-1).slice(0,240).normalize('NFKD').replace(/\p{M}/gu,'')
    .replace(/[^a-zA-Z0-9_. -]/g,'_').replace(/^[. ]+|[. ]+$/g,'').slice(0,80) || 'archivo';
}

export class Uploads {
  entries = new Map();
  bytes = 0;
  pending = 0;
  constructor(home) {
    this.dir = resolve(home,'uploads');
    mkdirSync(this.dir,{recursive:true,mode:0o700});
    if (!lstatSync(this.dir).isDirectory()) throw Error('El directorio de adjuntos no es válido');
    for (const file of readdirSync(this.dir,{withFileTypes:true})) {
      if (!file.isFile()) continue;
      const path = join(this.dir,file.name);
      if (/^\.part-[a-f0-9-]{36}$/.test(file.name)) { unlinkSync(path); continue; }
      const match = storedName.exec(file.name);
      if (!match) continue;
      const [,session,owner,id,name] = match;
      const stat = lstatSync(path);
      this.entries.set(id,{session,owner,name,path,bytes:stat.size,expires:stat.mtimeMs+retentionMs});
      this.bytes += stat.size;
    }
    this.prune();
  }

  prune(now = Date.now()) {
    for (const [id,file] of this.entries) {
      if (file.expires > now) continue;
      try { unlinkSync(file.path); } catch (e) { if (e.code !== 'ENOENT') continue; }
      this.entries.delete(id);
      this.bytes -= file.bytes;
    }
  }

  async save(readable, session, device, originalName, stillAllowed) {
    this.prune();
    if (this.bytes + (this.pending+1)*maxFileBytes > maxTotal || this.entries.size + this.pending >= maxEntries)
      throw Object.assign(Error('El espacio de adjuntos del servidor está lleno'),{status:507});
    const id = randomUUID();
    const owner = device;
    const name = safeName(originalName);
    const temp = join(this.dir,`.part-${id}`);
    const path = join(this.dir,`${session}_${owner}_${id}_${name}`);
    let bytes = 0;
    this.pending++;
    try {
      // Stop reading before closing the response so oversized chunked uploads can get a 413.
      async function* bounded() {
        for await (const chunk of readable.iterator({destroyOnReturn:false})) {
          bytes += chunk.length;
          if (bytes > maxFileBytes) throw Object.assign(Error('El archivo supera 20 MiB'),{status:413});
          yield chunk;
        }
      }
      await pipeline(Readable.from(bounded()),createWriteStream(temp,{flags:'wx',mode:0o600}));
      if (!stillAllowed()) throw Object.assign(Error('La conversación ha cambiado'),{status:409});
      renameSync(temp,path);
      this.entries.set(id,{session,owner,name,path,bytes,expires:Date.now()+retentionMs});
      this.bytes += bytes;
      return {id,name};
    } finally {
      this.pending--;
      try { unlinkSync(temp); } catch { /* already published or not created */ }
    }
  }

  paths(ids,session,device) {
    if (ids === undefined) return [];
    if (!Array.isArray(ids) || ids.length > 3 || new Set(ids).size !== ids.length ||
      ids.some(id=>typeof id !== 'string' || !uuid.test(id))) throw Error('Adjuntos no válidos');
    return ids.map(id=>{
      const file = this.entries.get(id);
      if (file?.session === session && file.owner === device && file.expires > Date.now()) {
        try { if (lstatSync(file.path).isFile()) return file.path; } catch { /* removed */ }
      }
      throw Error('Un archivo adjunto ya no está disponible. Quítalo y vuelve a subirlo.');
    });
  }
}
