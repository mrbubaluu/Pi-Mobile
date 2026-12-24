import { createServer } from 'node:https';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { randomUUID, createHash, X509Certificate } from 'node:crypto';
import { homedir, networkInterfaces } from 'node:os';
import { WebSocketServer, WebSocket } from 'ws';
import { Access } from './auth.mjs';
import { catalog, uuid } from './catalog.mjs';
import { Session } from './session.mjs';
import { transcribe, warmVoice, stopVoice, voiceStream } from './voice.mjs';
import { CallAgent } from './call-agent.mjs';
import { admin, adminActions, detachAdmin } from './admin.mjs';
import { projectDirectory } from './projects.mjs';
import { CompletionLog } from './completions.mjs';
import { ImagePreviews, imagePath } from './images.mjs';

const home = process.env.PI_MOBILE_HOME || join(homedir(), '.config/pi-mobile');
const access = new Access(home);
if (process.argv[2] === 'pair') {
  console.log('Código de un solo uso · 10 min · 5 intentos\n' + access.issue());
  process.exit();
}
if (process.argv[2] === 'devices') {
  const devices=access.list();
  if(!devices.length) console.log('Sin móviles vinculados');
  for(const d of devices) console.log(d.hash.slice(0,12),new Date(d.created).toISOString(),d.name || 'Android');
  process.exit();
}
if (process.argv[2] === 'revoke') {
  const id=process.argv[3];
  if(!id) {console.error('Indica el identificador de devices o --all');process.exit(1);}
  access.revoke(id==='--all'?undefined:id);
  process.exit();
}
const file = name => readFileSync(join(home,name));
const config = {...JSON.parse(file('config.json')), index:new Map()};
if(process.argv[2]==='profile') {
  const cert=new X509Certificate(file('cert.pem'));
  if(!cert.checkIP(config.host)) throw Error('El certificado no coincide con la IP del servidor');
  console.log('pimobile-v1|'+config.host+':'+config.port+'|'+cert.raw.toString('base64'));
  process.exit();
}
if(process.env.PI_MOBILE_NO_VOICE==='1') config.python=undefined;
const callAgent = config.python ? new CallAgent(home) : null;
if (config.host !== '127.0.0.1' && !networkInterfaces().tailscale0?.some(a=>a.address===config.host)) {
  throw Error('Se requiere una dirección local de tailscale0');
}
const sessions = new Map();
const previews = new ImagePreviews();
const completions = new CompletionLog(join(home, 'completions.json'));
const server = createServer({cert:file('cert.pem'), key:file('private.key'), minVersion:'TLSv1.2'}, (req,res)=>{
  const match = /^\/v1\/completions\?after=([a-f0-9-]{36}:[0-9]{1,16})$/.exec(req.url);
  const image = imagePath.exec(req.url);
  res.setHeader('Cache-Control','no-store');
  if (req.method !== 'GET' || (!match && !image)) { res.writeHead(404).end(); return; }
  const token = /^Bearer ([A-Za-z0-9_-]{43})$/.exec(req.headers.authorization ?? '')?.[1];
  try {
    if (!token || !access.authenticate({token})) { res.writeHead(401).end(); return; }
    if (image) {
      const preview = previews.get(image[1]);
      if (!preview) { res.writeHead(404).end(); return; }
      res.writeHead(200, {'Content-Type':preview.mime, 'Content-Length':preview.bytes.length,
        'X-Content-Type-Options':'nosniff'}).end(preview.bytes);
      return;
    }
    const result = JSON.stringify(completions.since(match[1]));
    res.writeHead(200, {'Content-Type':'application/json'}).end(result);
  } catch {
    res.writeHead(500).end();
  }
});
const wss = new WebSocketServer({noServer:true, maxPayload:3840000, perMessageDeflate:false});
const projectList=()=>({projects:Object.keys(config.projects),projectPaths:config.projects});
server.on('upgrade', (req,socket,head) => {
  if (req.url !== '/v1' || req.headers.origin || wss.clients.size >= 24) return socket.destroy();
  wss.handleUpgrade(req,socket,head, ws => wss.emit('connection',ws));
});
async function listing() {
  const all = new Map((await catalog(config)).map(item=>[item.id,item]));
  for (const [id,session] of sessions) {
    if (session.first || session.active || session.state.name || !all.has(id)) all.set(id,session.summary());
  }
  return [...all.values()].sort((a,b)=>b.modified-a.modified);
}
async function open(ws, {project,id}) {
  if (ws.opening) throw Error('Ya se está abriendo un chat');
  if (ws.session?.terminal?.owner===ws.device || ws.session?.changing) throw Error('Espera al cambio de sesión o cierra la terminal');
  if (!Object.hasOwn(config.projects,project)) throw Error('Proyecto no disponible');
  ws.opening = true;
  try {
    if (id && (!uuid.test(id) || !(await listing()).some(x=>x.id===id && x.project===project))) {
      ws.deliver({type:'missing',project});
      return;
    }
    id ||= randomUUID();
    let session = sessions.get(id);
    if (!session) {
      if (sessions.size >= 6) {
        const idle = [...sessions.values()].filter(x=>!x.active && (!x.clients.size ||
          (x === ws.session && x.clients.size === 1))).sort((a,b)=>a.changed-b.changed)[0];
        if (!idle) throw Error('Hay seis sesiones ocupadas');
        idle.clients.delete(ws);
        sessions.delete(idle.id);
        idle.rpc.close();
      }
      session = new Session(config, project, id, sessions, (summary,result)=>{
        completions.append(summary,result);
        for (const client of wss.clients) if (client.authenticated) client.deliver({type:'completions_changed',cursor:completions.cursor});
      }, block=>previews.save(block));
      sessions.set(id,session);
    }
    await session.ready;
    if(session.terminal && session.terminal.owner!==ws.device) {
      ws.deliver({type:'error',action:'open',error:'Otro móvil está usando esta terminal',lockedProject:project});
      return;
    }
    if (ws.readyState !== WebSocket.OPEN) return;
    ws.speech?.abort();
    ws.session?.clients.delete(ws);
    ws.session = session;
    session.clients.add(ws);
    ws.deliver(session.snapshot());
  } finally { ws.opening = false; }
}

wss.on('connection', ws => {
  ws.alive = true;
  ws.on('pong', ()=>{ ws.alive=true; });
  ws.on('error', ()=>ws.terminate());
  const timer = setTimeout(()=>ws.terminate(), 12000);
  ws.on('close', ()=>{
    clearTimeout(timer);
    ws.speech?.abort();
    detachAdmin(ws);
    ws.session?.terminal?.detach(ws);
    ws.session?.clients.delete(ws);
  });
  ws.deliver = data => {
    if (ws.bufferedAmount > 6e6) return ws.terminate();
    if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(data));
  };
  ws.on('message', async (raw,binary)=>{
    let msg;
    try {
      if (!binary && (raw.length < 256000 || ws.authenticated)) msg = JSON.parse(raw.toString());
      if (!ws.authenticated) {
        const auth = msg?.type === 'auth' && access.authenticate(msg);
        if (!auth) return ws.close(4003,'Credenciales no válidas');
        ws.authenticated = true;
        ws.device=createHash('sha256').update(auth.token||msg.token).digest('hex');
        clearTimeout(timer);
        ws.deliver({type:'welcome', ...auth, ...projectList(),completionCursor:completions.cursor,
          terminalFrames:true,chatImages:true,voice:!!config.python,voiceStream:!!config.python,callAgent:!!callAgent?.available});
        return;
      }
      if (binary) {
        if(!config.python) throw Error('Dictado desactivado en este servidor');
        const target = ws.session;
        if (!target) throw Error('Abre una sesión');
        const text = await transcribe(config.python,raw,ws.precise);
        if (ws.session===target) ws.deliver({type:'transcript',text});
        return;
      }
      if (!msg || typeof msg.type !== 'string' || (raw.length >= 256000 && msg.type !== 'prompt'))
        throw Error('Mensaje no válido o demasiado grande');
      if(msg.type==='voice_mode') {ws.precise=msg.precise===true;return;}
      if(msg.type==='project_dir') {
        if(ws.browsing) throw Error('Espera a que termine la operación de carpetas.');
        ws.browsing=true;
        try {
          const result=await projectDirectory(config,join(home,'config.json'),msg,ws.session?.project,
            ()=>ws.authenticated && ws.readyState===WebSocket.OPEN);
          if(result.created) {
            for(const client of wss.clients) if(client.authenticated)
              client.deliver({type:'projects',...projectList()});
          }
          ws.deliver({type:'project_dir',request:msg.request,result});
        } finally {ws.browsing=false;}
        return;
      }
      if (adminActions.has(msg.type)) return await admin(config,ws,msg);
      if (msg.type === 'list') return ws.deliver({type:'list',sessions:await listing()});
      if (msg.type === 'open') return await open(ws,msg);
      if (!ws.session || msg.session !== ws.session.id) throw Error('La conversación ha cambiado');
      if (msg.type==='voice_stream') return voiceStream(config.python,ws,msg);
      if (msg.type==='call_prepare' || msg.type==='call_filter') {
        if (!callAgent?.available) throw Error('Instala el intermediario local de llamada');
        if (typeof msg.request!=='string' || msg.request.length>80) throw Error('Identificador no válido');
        const target=ws.session;
        let result;
        try {
          if (msg.type==='call_prepare') await callAgent.prepare();
          else result=await callAgent.filter(msg.text);
        } catch {
          throw Error('El intermediario local no está disponible. No se envió nada a Pi.');
        }
        if (ws.session===target && ws.authenticated && msg.session===target.id)
          ws.deliver({type:msg.type,session:target.id,request:msg.request,...result});
        return;
      }
      await ws.session.run(msg,ws);
    } catch (e) {
      ws.deliver({type:'error', action:binary?'audio':msg?.type, request:msg?.request, error:e.message});
    }
  });
});
setInterval(()=>{
  completions.prune();
  previews.prune();
  for (const ws of wss.clients) {
    if (!ws.alive) ws.terminate();
    else { ws.alive = false; ws.ping(); }
  }
  for (const session of sessions.values()) {
    if (!session.clients.size && !session.active && Date.now()-session.changed>1800000) session.rpc.close();
  }
}, 30000).unref();
process.on('SIGUSR1', ()=>{
  const allowed=new Set(access.list().map(d=>d.hash));
  for(const ws of wss.clients) if(ws.device && !allowed.has(ws.device)) {
    ws.authenticated=false;
    ws.close(4003);
  }
  for(const s of sessions.values()) if(s.terminal && !allowed.has(s.terminal.owner)) s.terminal.close();
});
process.on('SIGTERM', ()=>{
  stopVoice();
  callAgent?.stop();
  for (const s of sessions.values()) {
    s.rpc?.close();
    s.terminal?.close();
  }
  for (const ws of wss.clients) ws.terminate();
  server.close();
});
warmVoice(config.python);
server.listen(config.port, config.host, ()=>console.log('Pi Mobile · ' + config.host + ':' + config.port));
