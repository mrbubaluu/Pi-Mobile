import { join,resolve } from 'node:path';
import {homedir} from 'node:os';
import { createReadStream, lstatSync, unlinkSync } from 'node:fs';
import { readdir, readFile, lstat } from 'node:fs/promises';
import { asText } from './timeline.mjs';

export const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i;

// Read Pi's own JSONL index without exposing a client-selected filesystem path.
export async function catalog(config, {internal=false}={}) {
  const items = [];
  let custom;
  try { custom=JSON.parse(await readFile(join(config.agentDir,'settings.json'),'utf8')).sessionDir; } catch {}
  for (const [project, cwd] of Object.entries(config.projects)) {
    const dir = custom ? resolve(cwd,custom.replace(/^~(?=\/|$)/,homedir())) :
      join(config.agentDir, 'sessions', '--' + cwd.slice(1).replace(/[/\\:]/g, '-') + '--');
    const files = await readdir(dir, {withFileTypes:true}).catch(()=>[]);
    for (const file of files) {
      if (!file.isFile() || !file.name.endsWith('.jsonl')) continue;
      const path = join(dir, file.name);
      try {
        const info = await lstat(path);
        if (!info.isFile()) continue;
        const {mtimeMs: modified,size,dev,ino} = info;
        const cache = config.index.get(path);
        if (cache?.modified === modified && cache.size === size && cache.dev === dev && cache.ino === ino) {
          if (cache.cwd===cwd) items.push({...cache,project});
          continue;
        }
        let line = '', header, title = '', first = '';
        for await (const chunk of createReadStream(path, {encoding:'utf8'})) {
          line += chunk;
          let n;
          while ((n = line.indexOf('\n')) !== -1) {
            const s = line.slice(0,n);
            line = line.slice(n+1);
            if (!header || s.startsWith('{"type":"session_info"') || !first) {
              let entry;
              try { entry = JSON.parse(s); } catch { continue; }
              if (!header) {
                if (entry.type !== 'session' || !uuid.test(entry.id) || entry.cwd !== cwd) throw Error();
                header = entry;
              }
              if (entry.type === 'session_info') title = entry.name;
              if (!first && entry.message?.role === 'user') first = asText(entry.message.content).trim();
            }
          }
        }
        if (!header) continue;
        const item = {id:header.id, project, title:(title || first || 'Conversación').slice(0,100), modified, size, path, cwd, dev, ino};
        config.index.set(path,item);
        items.push(item);
      } catch { /* A session can disappear while Pi is rotating it. */ }
    }
  }
  return internal ? items : items.map(({id,project,title,modified})=>({id,project,title,modified}));
}

export function removeSavedSession(config,item) {
  const info = lstatSync(item.path);
  if (!info.isFile() || info.dev !== item.dev || info.ino !== item.ino ||
      info.size !== item.size || info.mtimeMs !== item.modified)
    throw Error('El historial ha cambiado. Vuelve a intentarlo.');
  unlinkSync(item.path);
  config.index.delete(item.path);
}
