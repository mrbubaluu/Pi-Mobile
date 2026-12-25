import { test } from 'node:test';
import { strict as assert } from 'node:assert';
import { mkdtempSync, writeFileSync, readFileSync, rmSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { execFileSync, spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { get, request } from 'node:https';
import { setTimeout as wait } from 'node:timers/promises';
import { WebSocket } from 'ws';
import { Access } from '../auth.mjs';
import { Timeline } from '../timeline.mjs';

function temporary(t) {
  const dir = mkdtempSync(join(tmpdir(),'pi-mobile-'));
  t.after(()=>rmSync(dir,{recursive:true,force:true}));
  return dir;
}

test('Pairing codes expire, are rate limited, and never work twice', t=>{
  const dir = temporary(t);
  const a = new Access(dir);
  const code = a.issue();
  const {token} = a.authenticate({code});
  assert.equal(a.authenticate({code}),undefined);
  assert.deepEqual(a.authenticate({token}),{});
  assert.equal(readFileSync(a.devices,'utf8').includes(token),false);
  a.revoke();
  assert.equal(a.authenticate({token}),undefined);
  const next = a.issue();
  for(let i=0;i<5;i++) a.authenticate({code:next==='00000000'?'11111111':'00000000'});
  assert.equal(a.authenticate({code:next}),undefined);
  const expired = a.issue();
  a.save(a.pairing,{...JSON.parse(readFileSync(a.pairing)),expiry:1});
  assert.equal(a.authenticate({code:expired}),undefined);
});

test('Pi updates replace partial text and tool output, preserving arguments and history', ()=>{
  const timeline = new Timeline(()=>{});
  const message = (text)=>({role:'assistant',content:[{type:'text',text}]});
  timeline.event({type:'message_update',message:message('A')});
  timeline.event({type:'message_end',message:message('AB')});
  const core = {toolCallId:'1',toolName:'read'};
  timeline.event({...core,type:'tool_execution_start',args:{path:'README'}});
  timeline.event({...core,type:'tool_execution_end',result:{content:[{type:'text',text:'final'}]}});
  const rows = timeline.page().rows;
  assert.equal(rows.length,2);
  assert.equal(rows[0].text,'AB');
  assert.match(rows[1].args,/README/);
  assert.equal(rows[1].text,'final');
  assert.equal(rows[1].running,false);
  for(let i=0;i<100;i++) timeline.message({role:'user',content:String(i)});
  const page = timeline.page();
  assert.equal(page.rows.length,80);
  assert.equal(timeline.page(page.rows[0].id).rows.length,22);
});

// Local SSE fixture, real Pi RPC. No user credentials or paid API calls.
test('WSS + Pi: auth, live tools, steering, reconnect, preferences, providers and native TUI', {timeout:120000}, async t=>{
  const dir = temporary(t);
  const projects = {lab:join(dir,'lab')};
  const agentDir = join(dir,'agent');
  mkdirSync(projects.lab);
  mkdirSync(agentDir);
  writeFileSync(join(projects.lab,'example.txt'),'móvil');
  const image = {type:'image',mimeType:'image/png',
    data:'iVBORw0KGgoAAAANSUhEUgAAAAwAAAAICAIAAABChommAAAAEUlEQVR4nGMIaNhAEDGMKgIAIgWQAWA5IBkAAAAASUVORK5CYII='};
  const providerImages = [];
  const model = createServer(async (req,res)=>{
    let body = '';
    for await (const chunk of req) body+=chunk;
    const messages = JSON.parse(body).messages;
    providerImages.push(...messages.filter(m=>m.role==='user' && Array.isArray(m.content))
      .flatMap(m=>m.content.filter(c=>c.type==='image_url').map(c=>c.image_url.url)));
    res.writeHead(200,{'Content-Type':'text/event-stream'});
    const delta = (delta,finish_reason=null)=>res.write('data: '+JSON.stringify({
      model:'fixture',object:'chat.completion.chunk',id:'local',created:Math.floor(Date.now()/1000),
      choices:[{index:0,delta,finish_reason}]
    })+'\n\n');
    delta({role:'assistant'});
    if (messages.some(m=>m.role==='tool')) {
      await wait(180);
      delta({content:'Listo'});
      await wait(300);
      delta({content:' en Pi'});
      delta({},'stop');
    } else {
      delta({tool_calls:[{index:0,id:'call_1',type:'function',function:{name:'read',arguments:'{"path":"example.txt"}'}}]});
      delta({},'tool_calls');
    }
    res.end('data: [DONE]\n\n');
  });
  model.listen(0,'127.0.0.1');
  await once(model,'listening');
  t.after(()=>model.close());
  const provider = {baseUrl:'http://127.0.0.1:'+model.address().port+'/v1',api:'openai-completions',apiKey:'local',models:[{id:'fixture',input:['text','image']}]};
  writeFileSync(join(agentDir,'models.json'),JSON.stringify({providers:{fixture:provider}}));
  const port = 28000+Math.floor(Math.random()*20000);
  const python=join(dir,'voice-fixture');
  writeFileSync(python,readFileSync(new URL('./voice.fixture',import.meta.url)),{mode:0o700});
  const config = {projects,agentDir,python,pi:'pi',args:['--provider','fixture','--model','fixture','--no-context-files','--no-extensions'],host:'127.0.0.1',port};
  writeFileSync(join(dir,'config.json'),JSON.stringify(config));
  execFileSync('openssl',['req','-new','-x509','-newkey','ec','-pkeyopt','ec_paramgen_curve:prime256v1','-nodes',
    '-keyout','private.key','-out','cert.pem','-days','1','-subj','/CN=test','-addext','subjectAltName=IP:127.0.0.1'],{cwd:dir,stdio:'ignore'});
  let child;
  async function start() {
    child = spawn('node',['main.mjs'],{env:{...process.env,PI_MOBILE_HOME:dir,PI_CODING_AGENT_DIR:agentDir}});
    child.stderr.pipe(process.stderr);
    await once(child.stdout,'data');
  }
  await start();
  t.after(()=>child.kill());
  const connect = async ()=>{
    const ws = new WebSocket('wss://127.0.0.1:'+port+'/v1',{ca:readFileSync(join(dir,'cert.pem'))});
    t.after(()=>ws.terminate());
    const queue=[];
    ws.on('message',raw=>queue.push(JSON.parse(raw.toString())));
    ws.sendMsg = (type,args={})=>ws.send(JSON.stringify({type,...args}));
    ws.next = async (type,condition=()=>true)=>{
      for(let i=0;i<500;i++){
        const idx=queue.findIndex(e=>e.type===type && condition(e));
        if(idx>=0) return queue.splice(idx,1)[0];
        if(queue.some(e=>e.type==='error')) throw Error(JSON.stringify(queue.find(e=>e.type==='error')));
        await wait(25);
      }
      throw Error('Missing '+type+' '+JSON.stringify(queue).slice(-2000));
    };
    await once(ws,'open');
    return ws;
  };
  let ws=await connect();
  ws.sendMsg('list');
  assert.equal((await once(ws,'close'))[0],4003);
  ws=await connect();
  const code = new Access(dir).issue();
  ws.sendMsg('auth',{code});
  const {token,completionCursor,chatImages,chatFiles,deleteSessions,voiceStream}=await ws.next('welcome');
  assert.equal(voiceStream,true);
  assert.equal(chatImages,true);
  assert.equal(chatFiles,true);
  assert.equal(deleteSessions,true);
  const getCompletions=(cursor,token)=>new Promise((resolve,reject)=>{
    get(`https://127.0.0.1:${port}/v1/completions?after=${cursor}`,{
      ca:readFileSync(join(dir,'cert.pem')), headers:token ? {Authorization:`Bearer ${token}`} : {}
    }, async res=>{
      let body='';
      for await (const chunk of res) body+=chunk;
      resolve({status:res.statusCode, data:body ? JSON.parse(body) : null});
    }).on('error',reject);
  });
  assert.equal((await getCompletions(completionCursor)).status,401);
  ws.sendMsg('open',{project:'../outside'});
  await ws.next('error');
  ws.sendMsg('open',{project:'lab'});
  const initial=(await ws.next('snapshot')).state;
  const session=initial.id;
  const stream={session,request:crypto.randomUUID(),mode:'dictation'};
  ws.sendMsg('voice_stream',{...stream,index:0,op:'data',pcm:Buffer.alloc(4096,65).toString('base64')});
  assert.deepEqual(await ws.next('voice_result'),{type:'voice_result',session,request:stream.request,text:'A',final:false});
  ws.sendMsg('voice_stream',{...stream,index:1,op:'data',pcm:Buffer.alloc(4096,66).toString('base64')});
  ws.sendMsg('voice_stream',{...stream,index:2,op:'finish'});
  assert.deepEqual(await ws.next('voice_result',m=>m.final),{type:'voice_result',session,request:stream.request,text:'AB',final:true});
  assert.equal(initial.stats.cost,0);
  assert.ok(initial.stats.contextUsage.contextWindow>0);
  assert.equal(initial.stats.sessionFile,undefined);
  const second=await connect();
  second.sendMsg('auth',{code:new Access(dir).issue()});
  assert.equal((await second.next('welcome')).projectPaths.lab,projects.lab);
  ws.sendMsg('project_dir',{op:'browse',path:dir,request:'begin'});
  const parent=(await ws.next('project_dir')).result;
  assert.ok(parent.folders.includes('lab'));
  ws.sendMsg('project_dir',{op:'mkdir',path:dir,stamp:parent.stamp,name:'Mi sitio'});
  const created=(await ws.next('project_dir')).result;
  ws.sendMsg('project_dir',{op:'register',path:created.path,stamp:created.stamp,name:'Sitio'});
  assert.equal((await ws.next('project_dir')).result.project,'Sitio');
  assert.equal((await second.next('projects')).projectPaths.Sitio,join(dir,'Mi sitio'));
  second.sendMsg('open',{project:'Sitio'});
  const site=(await second.next('snapshot')).state;
  assert.equal(site.project,'Sitio');
  second.sendMsg('workspace',{session:site.id,op:'list'});
  assert.deepEqual((await second.next('workspace')).result.items,[]);
  ws.sendMsg('workspace',{session,op:'read',path:'example.txt',request:'editor-1'});
  const file=await ws.next('workspace');
  assert.equal(file.request,'editor-1');
  assert.equal(file.session,session);
  assert.equal(file.result.text,'móvil');
  ws.sendMsg('workspace',{session,op:'status'});
  assert.deepEqual((await ws.next('workspace')).result.repos,[]);
  ws.sendMsg('workspace',{session,op:'read',path:'../config.json'});
  assert.equal((await ws.next('error')).action,'workspace');
  ws.sendMsg('prompt',{session,mode:'steer',message:'Read the sample\u2028file',request:'invalid',images:[{...image,data:'invalid'}]});
  assert.equal((await ws.next('error')).request,'invalid');
  const postFile=(token,session,headers={})=>new Promise((resolve,reject)=>{
    const req = request(`https://127.0.0.1:${port}/v1/uploads/${session}?name=..%2FMi%20archivo.txt`,{
      method:'POST',ca:readFileSync(join(dir,'cert.pem')),headers:{...(token && {Authorization:`Bearer ${token}`}),...headers}
    },async res=>{
      let body='';
      for await (const chunk of res) body+=chunk;
      resolve({status:res.statusCode,data:body ? JSON.parse(body) : null});
    }).on('error',reject);
    req.end('contenido adjunto');
  });
  assert.equal((await postFile(undefined,session)).status,401);
  assert.equal((await postFile(token,site.id)).status,409);
  assert.equal((await postFile(token,session,{'Content-Length':21*1024*1024})).status,413);
  const upload = await postFile(token,session);
  assert.equal(upload.status,201);
  assert.equal(upload.data.name,'Mi archivo.txt');
  second.sendMsg('prompt',{session:site.id,mode:'steer',message:'',files:[upload.data.id]});
  assert.equal((await second.next('error')).action,'prompt');
  ws.send(JSON.stringify({type:'prompt',session,mode:'steer',message:'Read the sample\u2028file',request:'1',
    images:[image],files:[upload.data.id]}).padEnd(300000));
  await ws.next('prompt');
  const imagePatch = await ws.next('patch',e=>e.rows.some(r=>r.role==='user' && r.images?.length));
  const rowWithImage = imagePatch.rows.find(r=>r.role==='user' && r.images?.length);
  const attachedPath = JSON.parse(rowWithImage.text.split('\n').at(-1).slice(2).replace(/\[Imagen\]$/,''));
  assert.ok(attachedPath.startsWith(join(dir,'uploads')+'/'));
  assert.equal(readFileSync(attachedPath,'utf8'),'contenido adjunto');
  const readSample = r=>r.role==='tool' && r.text==='móvil';
  if (!imagePatch.rows.some(readSample)) await ws.next('patch',e=>e.rows.some(readSample));
  const getImage = (token) => new Promise((resolve,reject)=>{
    get(`https://127.0.0.1:${port}${rowWithImage.images[0]}`,{
      ca:readFileSync(join(dir,'cert.pem')), headers:token ? {Authorization:`Bearer ${token}`} : {}
    }, async res=>{
      const chunks = [];
      for await (const chunk of res) chunks.push(chunk);
      resolve({status:res.statusCode, headers:res.headers, bytes:Buffer.concat(chunks)});
    }).on('error',reject);
  });
  assert.equal((await getImage()).status,401);
  const preview = await getImage(token);
  assert.equal(preview.status,200);
  assert.equal(preview.headers['cache-control'],'no-store');
  assert.ok(providerImages.includes(`data:${preview.headers['content-type']};base64,${preview.bytes.toString('base64')}`));
  await ws.next('state',e=>e.state.stats?.toolCalls>=1);
  await ws.next('patch',e=>e.rows.some(r=>r.text==='Listo' && r.running));
  ws.sendMsg('prompt',{session,mode:'followUp',message:'Continue',request:'2'});
  await ws.next('state',e=>e.state.queued.length>0);
  ws.close();
  async function resume() {
    const client = await connect();
    client.sendMsg('auth',{token});
    await client.next('welcome');
    client.sendMsg('open',{project:'lab',id:session});
    return client;
  }
  const signal=await second.next('completions_changed');
  second.close();
  ws=await resume();
  const snapshot = await ws.next('snapshot');
  assert.ok(snapshot.rows.some(x=>x.text==='Listo en Pi'));
  assert.ok(snapshot.rows.some(x=>x.text==='Continue'));
  assert.deepEqual(snapshot.state.levels,['off']);
  const {data:finished}=await getCompletions(completionCursor,token);
  assert.equal(finished.cursor,signal.cursor);
  assert.equal(finished.items.length,1);
  assert.equal(finished.items[0].id,session);
  assert.equal(finished.items[0].text,'Listo en Pi');
  assert.equal(finished.items[0].status,'done');
  assert.deepEqual((await getCompletions(finished.cursor,token)).data.items,[]);
  ws.sendMsg('provider_usage',{session});
  const usage=await ws.next('provider_usage');
  assert.equal(usage.provider,'fixture');
  assert.ok(usage.local.responses>=2);
  ws.sendMsg('get_session_stats',{session});
  assert.equal((await ws.next('get_session_stats')).stats.toolCalls,1);
  ws.sendMsg('set_session_name',{session,name:'Demo'});
  await ws.next('state',s=>s.state.name==='Demo');
  ws.close();
  child.kill();
  await once(child,'close');
  await start();
  assert.deepEqual((await getCompletions(completionCursor,token)).data,finished);
  const afterRestart=await connect();
  afterRestart.sendMsg('auth',{token});
  assert.equal((await afterRestart.next('welcome')).projectPaths.Sitio,join(dir,'Mi sitio'));
  afterRestart.close();
  ws=await resume();
  const restored = await ws.next('snapshot');
  assert.ok(restored.rows.some(x=>x.role==='tool' && x.text==='móvil'));
  assert.equal(restored.state.name,'Demo');
  ws.sendMsg('get_tree',{session});
  const tree = (await ws.next('get_tree')).entries;
  assert.ok(tree.some(e=>e.current));
  assert.ok(tree.some(e=>e.role==='user' && e.text==='Continue'));
  ws.sendMsg('get_fork_messages',{session});
  const decisions = (await ws.next('get_fork_messages')).messages;
  assert.equal(decisions.length,2);
  ws.sendMsg('fork',{session,entryId:decisions[1].entryId});
  const branch = (await ws.next('snapshot')).state.id;
  assert.notEqual(branch,session);
  assert.equal((await ws.next('draft')).text,'Continue');
  ws.sendMsg('clone',{session:branch});
  assert.notEqual((await ws.next('snapshot')).state.id,branch);
  ws.sendMsg('list');
  assert.ok((await ws.next('list')).sessions.some(s=>s.id===session));
  ws.sendMsg('admin');
  const menu=await ws.next('admin');
  assert.ok(menu.providers.some(p=>p.id==='openai'));
  assert.ok(menu.commands.some(p=>p.name==='trust'));
  ws.sendMsg('preference',{key:'editorPaddingX',value:'7'});
  await ws.next('error');
  ws.sendMsg('preference',{key:'editorPaddingX',value:'2'});
  assert.equal((await ws.next('admin')).preferences.find(f=>f.id==='editorPaddingX').value,2);
  const secret='secret-test-value';
  ws.sendMsg('provider_add',{provider:'lab-two',url:provider.baseUrl,api:'openai-completions',models:'test-one,test-two',key:secret});
  const saved=await ws.next('admin');
  assert.ok(saved.providers.some(p=>p.id==='lab-two' && p.stored));
  assert.ok(!JSON.stringify(saved).includes(secret));
  assert.ok(!readFileSync(join(agentDir,'models.json'),'utf8').includes(secret));
  ws.sendMsg('open',{project:'lab',id:session});
  await ws.next('snapshot',m=>m.state.id===session);
  ws.sendMsg('reload_pi',{session});
  await ws.next('snapshot');
  ws.sendMsg('get_available_models',{session});
  assert.ok((await ws.next('get_available_models')).models.some(m=>m.id==='test-two'));
  ws.sendMsg('provider_logout',{provider:'lab-two'});
  assert.ok(!(await ws.next('admin')).providers.find(p=>p.id==='lab-two').stored);
  ws.sendMsg('bash',{session,command:'echo terminado; sleep 0.3',exclude:true});
  const partial=await ws.next('patch',e=>e.rows.some(r=>r.title==='Terminal' && r.running && r.text.includes('terminado')));
  const bash=partial.rows.find(r=>r.title==='Terminal');
  await ws.next('patch',e=>e.rows.some(r=>r.id===bash.id && !r.running && r.text.includes('terminado')));
  ws.sendMsg('terminal_open',{session,kind:'custom'});
  await ws.next('error');
  ws.sendMsg('terminal_open',{session});
  await ws.next('state',s=>s.state.native);
  ws.sendMsg('terminal_attach',{session,cols:70,rows:30});
  await ws.next('terminal_data',s=>s.reset);
  await ws.next('terminal_data',e=>e.data.includes('fixture'));
  await ws.next('terminal_data',e=>e.data.includes('Listo en Pi'));
  ws.sendMsg('terminal_write',{session,data:'/settings\r'});
  await ws.next('terminal_data',e=>e.data.includes('Auto-compact'));
  ws.close();
  ws=await resume();
  await ws.next('snapshot',s=>s.state.native);
  ws.sendMsg('terminal_attach',{session,cols:70,rows:30});
  await ws.next('terminal_data',s=>s.reset && s.data.includes('Auto-compact'));
  const frameText=f=>f.lines.map(l=>l.map(r=>r[1]).join('')).join('\n');
  ws.sendMsg('terminal_attach',{session,cols:52,rows:30,frames:true});
  await ws.next('terminal_frame',f=>frameText(f).includes('Auto-compact'));
  ws.sendMsg('terminal_write',{session,data:'\x1b[B'});
  const settings=await ws.next('terminal_frame',f=>f.cols===52 && frameText(f).includes('Auto-compact'));
  if(process.env.PI_TEST_FRAME) writeFileSync(process.env.PI_TEST_FRAME,JSON.stringify(settings));
  ws.sendMsg('terminal_size',{session,cols:55,rows:23});
  await ws.next('terminal_frame',f=>f.cols===55 && f.lines.length===23);
  ws.sendMsg('terminal_close',{session});
  await ws.next('snapshot',s=>!s.state.native && s.state.id===session);
  ws.sendMsg('terminal_open',{session,kind:'shell'});
  await ws.next('state',s=>s.state.terminalKind==='shell');
  ws.sendMsg('terminal_attach',{session,cols:55,rows:12,frames:true});
  await ws.next('terminal_frame',f=>frameText(f).trim().length>0);
  ws.sendMsg('terminal_write',{session,data:" pwd; cd ..; printf '\\033[32mPrueba_%d_ñ\\033[0m\\n' $((10+3))\r"});
  const f=await ws.next('terminal_frame',f=>frameText(f).includes('Prueba_13_ñ'));
  assert.ok(frameText(f).includes(projects.lab));
  assert.ok(f.lines.flat().some(r=>r[1].includes('Prueba_13_ñ') && r[2]!==0xe7e7e7));
  ws.close();
  const other=await connect();
  other.sendMsg('auth',{code:new Access(dir).issue()});
  await other.next('welcome');
  other.sendMsg('open',{project:'lab',id:session});
  await other.next('error');
  other.close();
  ws=await resume();
  await ws.next('snapshot',s=>s.state.terminalKind==='shell');
  ws.sendMsg('terminal_attach',{session,cols:55,rows:12,frames:true});
  await ws.next('terminal_frame',f=>frameText(f).includes('Prueba_13_ñ'));
  ws.sendMsg('terminal_write',{session,data:" seq 1 36; pwd\r"});
  await ws.next('terminal_frame',f=>frameText(f).includes('36\n'+dir+'\n'));
  ws.sendMsg('terminal_scroll',{session,delta:8});
  await ws.next('terminal_frame',f=>f.offset===8);
  ws.sendMsg('terminal_write',{session,data:' exit\r'});
  await ws.next('snapshot',s=>!s.state.native && s.state.id===session);
  const observer = await resume();
  await observer.next('snapshot');
  const deletion = {project:'lab',id:session,request:crypto.randomUUID()};
  ws.sendMsg('delete_session',deletion);
  assert.match((await ws.next('error')).error,/está en uso/);
  observer.sendMsg('open',{project:'lab'});
  await observer.next('snapshot');
  ws.sendMsg('delete_session',deletion);
  assert.equal((await ws.next('session_deleted')).request,deletion.request);
  assert.equal((await observer.next('session_deleted')).id,session);
  ws.sendMsg('list');
  assert.ok(!(await ws.next('list')).sessions.some(s=>s.id===session));
  ws.sendMsg('open',{project:'lab',id:session});
  await ws.next('missing');
  assert.equal(readFileSync(attachedPath,'utf8'),'contenido adjunto');
});

test('OAuth keeps callback URLs, selections and codes out of chat and clears state', async ()=>{
  const {oauthLogin}=await import('../admin.mjs');
  const output=[];
  const ws={deliver:event=>output.push(event)};
  const auth={login:async (provider,type,cb)=>{
    assert.equal(provider,'fixture');
    assert.equal(type,'oauth');
    const choice=cb.prompt({type:'select',message:'Método',options:[{label:'Local',id:'local'}]});
    ws.oauth.answer('local');
    assert.equal(await choice,'local');
    cb.notify({type:'auth_url',url:'https://example.invalid/login'});
    const code=cb.prompt({type:'manual_code',message:'Código'});
    ws.oauth.answer('private-code');
    assert.equal(await code,'private-code');
    const prompt=cb.prompt({type:'secret',message:'Código'});
    ws.oauth.answer('credential');
    assert.equal(await prompt,'credential');
    cb.notify({type:'device_code',verificationUri:'https://example.invalid/device',userCode:'device-code'});
  }};
  await oauthLogin(ws,auth,'fixture');
  assert.equal(ws.oauth,null);
  assert.ok(output.every(m=>m.type==='oauth'));
  assert.ok(!JSON.stringify(output).includes('private-code'));
  assert.ok(!JSON.stringify(output).includes('credential'));
  assert.equal(output.at(-1).code,'device-code');
});

test('Pi 1.11 deltas rebuild indexed blocks, final corrections and hidden system events',()=>{
  const t=new Timeline(()=>{});
  t.event({type:'message_end',message:{role:'system',content:'private'}});
  const update=(type,contentIndex,delta,content)=>t.event({type:'message_update',assistantMessageEvent:{type,contentIndex,delta,content}});
  update('text_delta',1,'Mu');
  update('thinking_delta',0,'Razonamiento');
  update('text_delta',1,'ndo');
  update('text_end',1,null,'Mundo.');
  assert.deepEqual(t.page().rows.map(r=>[r.text,r.thinking,r.running]),[['Mundo.','Razonamiento',true]]);
  t.event({type:'message_end',message:{role:'assistant',content:[{type:'text',text:'Hola'}]}});
  update('text_delta',0,'Segundo');
  assert.deepEqual(t.page().rows.map(r=>r.text),['Hola','Segundo']);
});

test('Device revocation is selective and keeps the remaining token valid',t=>{
  const access=new Access(temporary(t));
  const a=access.authenticate({code:access.issue(),deviceName:'A'});
  const b=access.authenticate({code:access.issue(),deviceName:'B'});
  assert.equal(access.list().length,2);
  assert.throws(()=>access.revoke('unknown'));
  access.revoke(access.list()[0].hash.slice(0,12));
  assert.equal(access.authenticate(a),undefined);
  assert.deepEqual(access.authenticate(b),{});
  assert.equal(access.list()[0].name,'B');
});

test('Provider usage separates key limits from balance and never forwards credentials or raw responses',async()=>{
  const {accountUsage,localUsage}=await import('../usage.mjs');
  const resolve=async()=>({apiKey:'private-fixture-key'});
  let count=0;
  const get=async(url,options)=>{
    count++;
    assert.equal(options.redirect,'error');
    assert.equal(options.headers.Authorization,'Bearer private-fixture-key');
    return {ok:true,json:async()=>({data:url.endsWith('/key')?
      {limit:7,limit_remaining:3,usage_daily:0,label:'private'}:{total_credits:8,total_usage:2}})};
  };
  const usage=await accountUsage('openrouter','https://openrouter.ai/api/v1',resolve,get);
  assert.equal(usage.balance,6);
  assert.equal(usage.keyRemaining,3);
  assert.equal(usage.daily,0);
  assert.ok(!JSON.stringify(usage).includes('private'));
  await accountUsage('openrouter','https://example.invalid',resolve,get);
  await accountUsage('other','https://example.invalid',resolve,get);
  assert.equal(count,2);
  const codex=await accountUsage('openai-codex','https://chatgpt.com/backend-api',resolve,async()=>({ok:true,json:async()=>({
    rate_limit:{primary_window:{used_percent:20,limit_window_seconds:18000,reset_at:1700000000}},credits:{balance:'0'}})}));
  assert.equal(codex.windows[0].used,20);
  assert.equal(codex.balance,0);
  const entries=['a','b','a'].map(provider=>({type:'message',message:{provider,role:'assistant',usage:{input:10,output:2,cost:{total:1}}}}));
  assert.deepEqual(localUsage(entries,'a'),{responses:2,tokens:24,cost:2});
});
