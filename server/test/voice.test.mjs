import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, writeFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { voiceStream, transcribe, stopVoice } from '../voice.mjs';

// Stand-in length-prefixed worker: distinguish leaked/cancelled packets by their first byte.
test('STT ownership, partials, final, cancellation and legacy binary clients', {timeout:10000}, async t=>{
  const dir=mkdtempSync(join(tmpdir(),'pi-stt-'));
  const worker=join(dir,'worker');
  t.after(()=>{ stopVoice(); rmSync(dir,{recursive:true,force:true}); });
  writeFileSync(worker,readFileSync(new URL('./voice.fixture',import.meta.url)),{mode:0o700});
  const messages=[];
  const ws={session:{id:'s'},deliver:m=>messages.push(m)};
  const msg=(request,index,op='data',letter='A')=>({session:'s',mode:'call',request,index,op,
    pcm:Buffer.alloc(8192,letter).toString('base64')});
  const first=randomUUID(),second=randomUUID();
  voiceStream(worker,ws,msg(first,0));
  assert.throws(()=>voiceStream(worker,{session:ws.session},msg(second,0)),/otra transcripción/);
  await assert.rejects(transcribe(worker,Buffer.alloc(8000)),/otra transcripción/);
  await ws.speech.queue;
  assert.equal(messages[0].text,'A');
  assert.equal(messages[0].final,false);
  voiceStream(worker,ws,msg(first,1,'finish'));
  voiceStream(worker,ws,msg(first,2,'cancel'));
  voiceStream(worker,ws,msg(second,0,'data','B'));
  voiceStream(worker,ws,msg(second,1,'data','C'));
  voiceStream(worker,ws,msg(second,2,'finish'));
  await ws.speech.queue;
  assert.deepEqual(messages.filter(m=>m.final),[{session:'s',request:second,type:'voice_result',text:'BC',final:true}]);
  assert.equal(ws.speech,null);
  assert.throws(()=>voiceStream(worker,ws,msg(first,2)),/Secuencia/);
  assert.throws(()=>voiceStream(worker,ws,{...msg(first,0),pcm:'xxxx!'}),/Secuencia/);
  voiceStream(worker,ws,msg(first,0));
  assert.throws(()=>voiceStream(worker,ws,msg(first,0)),/Secuencia/);
  assert.equal(await transcribe(worker,Buffer.alloc(8000)),'legacy');
  assert.equal(await transcribe(worker,Buffer.alloc(8000),true),'turbo');
  assert.equal(await transcribe(worker,Buffer.alloc(8000)),'legacy');
});
