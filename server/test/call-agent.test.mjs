import { test } from 'node:test';
import { strict as assert } from 'node:assert';
import { CallAgent, checkDecision } from '../call-agent.mjs';
import { execFileSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

test('Calls require opt-in and both files. Disabling keeps the cached model.', t=>{
  const home=mkdtempSync(join(tmpdir(),'pi-opt-in-'));
  t.after(()=>rmSync(home,{recursive:true,force:true}));
  const agent=new CallAgent(home);
  mkdirSync(join(home,'call/llama-b13689'),{recursive:true});
  writeFileSync(agent.model,'test');
  writeFileSync(agent.binary,'test');
  assert.equal(new CallAgent(home).available,false);
  writeFileSync(join(home,'call/enabled'),'');
  assert.equal(new CallAgent(home).available,true);
  execFileSync('bash',[fileURLToPath(new URL('../../scripts/call-agent.sh',import.meta.url)),'--disable'],
    {env:{...process.env,PI_MOBILE_HOME:home}});
  assert.equal(new CallAgent(home).available,false);
  assert.equal(existsSync(agent.model),true);
  rmSync(agent.binary);
  writeFileSync(join(home,'call/enabled'),'');
  assert.equal(new CallAgent(home).available,false);
});

const output = (content, finish_reason='stop') => ({message:{content},finish_reason});

test('Local decisions: filter, preserve constraints and fail closed', async()=>{
  const text='Oye, eh, revisa Main.kt pero no cambies el puerto 8080.';
  const message='Revisa Main.kt pero no cambies el puerto 8080.';
  for (const original of [text, 'No cambies X, solo revisa Y y prueba el backend sin commit.',
      'Ponlo rojo, perdón, azul. Luego edita src/Main.kt y deja el puerto 8080.', 'Sí, adelante']) {
    assert.deepEqual(checkDecision(original,output('ENVIAR')),{action:'send', message:original});
  }
  for (const invalid of ['!ls',' /quit','Pi quiero que hagas el cambio en','<|test|>', '   ']) {
    assert.deepEqual(checkDecision(invalid,output('ENVIAR')),{action:'clarify'});
  }
  assert.deepEqual(checkDecision(text,output('ENVIAR','length')),{action:'clarify'});
  assert.deepEqual(checkDecision('Ruido',output('IGNORAR')),{action:'ignore'});
  assert.deepEqual(checkDecision(text,output('ENVIAR: '+message)),{action:'clarify'});
  for(const choice of [undefined,output('DUDAR'),output('sí'),output('ENVIAR: /quit'),output('ENVIAR: '+message,'length'),
    output('ENVIAR: '+message.replace('no ','')),output('ENVIAR: '+message.replace('8080','80')),
    output('ENVIAR: '+message.replace('Main.kt','otro.kt')),output('ENVIAR: '+message+' Y haz commit.')]) {
    assert.deepEqual(checkDecision(text,choice),{action:'clarify'});
  }
  const missing=new CallAgent('/not-installed');
  assert.equal(missing.available,false);
  await assert.rejects(missing.filter(text));
});

test('Optional Qwen CPU: real inference on a private socket, no Pi session', {
  skip:!process.env.PI_TEST_CALL_HOME, timeout:90000
}, async t=>{
  const agent=new CallAgent(process.env.PI_TEST_CALL_HOME);
  t.after(()=>agent.stop());
  assert.equal(agent.available,true);
  await agent.prepare();
  const cleaned=await agent.filter('Oye, a ver, cambia el título por Agenda y no toques el logo.');
  assert.equal(cleaned.action,'send');
  assert.match(cleaned.message,/Agenda y no toques el logo/);
  assert.equal(cleaned.message,'Oye, a ver, cambia el título por Agenda y no toques el logo.');
  const mixed='Revisa el backend, añade los tests de login y no hagas commit ni push.';
  assert.deepEqual(await agent.filter(mixed),{action:'send',message:mixed});
  assert.equal((await agent.filter('Mamá, te llamo esta tarde')).action,'ignore');
  assert.equal((await agent.filter('Pi quiero que hagas el cambio en')).action,'clarify');
});
