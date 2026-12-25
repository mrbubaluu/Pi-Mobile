import { test } from 'node:test';
import { strict as assert } from 'node:assert';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, readdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import { Uploads, maxFileBytes } from '../uploads.mjs';

const session = randomUUID();
const device = 'a'.repeat(64);
function store(t) {
  const home = mkdtempSync(join(tmpdir(),'pi-upload-'));
  t.after(()=>rmSync(home,{recursive:true,force:true}));
  return {home,uploads:new Uploads(home)};
}

test('Chat files remain private and scoped to the original chat and device across restarts', async t=>{
  const {home,uploads} = store(t);
  const payload = Buffer.from([0,1,255,4]);
  const {name,id} = await uploads.save(Readable.from([payload]),session,device,'../Foto café.png',()=>true);
  assert.equal(name,'Foto cafe.png');
  const restarted = new Uploads(home);
  const [path] = restarted.paths([id],session,device);
  assert.deepEqual(readFileSync(path),payload);
  assert.equal(statSync(path).mode & 0o777,0o600);
  assert.throws(()=>restarted.paths([id],randomUUID(),device),/no está disponible/);
  assert.throws(()=>restarted.paths([id],session,'b'.repeat(64)),/no está disponible/);
  assert.throws(()=>restarted.paths([path],session,device),/no válidos/);
  assert.throws(()=>restarted.paths([id,id],session,device),/no válidos/);
  restarted.prune(Date.now() + 8 * 86400000);
  assert.deepEqual(readdirSync(restarted.dir),[]);
  assert.throws(()=>restarted.paths([id],session,device),/no está disponible/);
});

test('Oversized and stale uploads leave no partial files', async t=>{
  const {uploads} = store(t);
  const chunk = Buffer.alloc(1024*1024);
  const chunks = Array(maxFileBytes / chunk.length + 1).fill(chunk);
  const save = (source,allowed)=>uploads.save(Readable.from(source),session,device,'test',allowed);
  await assert.rejects(save(chunks,()=>true),{status:413});
  await assert.rejects(save([chunk],()=>false),{status:409});
  assert.deepEqual(readdirSync(uploads.dir),[]);
  assert.equal(uploads.pending,0);
});
