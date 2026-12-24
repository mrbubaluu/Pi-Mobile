import { dirname, join } from 'node:path';
import { realpathSync, readFileSync, existsSync, writeFileSync, renameSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import { changePreference, preferences } from './preferences.mjs';

// Load the very same Pi distribution as the configured CLI, including its provider registry.
async function sdk(config) {
  const bin = config.pi.includes('/') ? config.pi : execFileSync('which',[config.pi],{encoding:'utf8'}).trim();
  const dist = dirname(realpathSync(bin));
  const module = file=>import(pathToFileURL(join(dist,file)));
  const [{AuthStorage},{ModelRegistry},{FileSettingsStorage},{BUILTIN_SLASH_COMMANDS}] = await Promise.all([
    module('core/auth-storage.js'), module('core/model-registry.js'),module('core/settings-manager.js'),module('core/slash-commands.js')
  ]);
  return {AuthStorage,ModelRegistry,FileSettingsStorage,commands:BUILTIN_SLASH_COMMANDS};
}
function credentials(auth) {
  if(auth.drainErrors().length) throw Error('Pi no pudo acceder a las credenciales');
}
function providers(auth,registry) {
  const oauth=auth.getOAuthProviders().map(p=>p.id);
  const known = new Set([...registry.getAll().map(m=>m.provider), ...auth.list(), ...oauth]);
  return [...known].map(id=>{
    const status = registry.getProviderAuthStatus(id);
    return {id,name:registry.getProviderDisplayName(id), stored:auth.has(id), source:status.source,
      oauth:oauth.includes(id), api:!['openai-codex','github-copilot','amazon-bedrock','google-vertex'].includes(id)};
  }).sort((a,b)=>Number(b.stored)-Number(a.stored)||a.name.localeCompare(b.name));
}
function validateKey(key) {
  if (typeof key!=='string' || !key.trim() || key.length>8192 || /[\r\n\0]/.test(key) || key.trim().startsWith('!'))
    throw Error('Introduce una clave de API válida');
  return key.trim();
}
function createCustom(path,auth,req,known) {
  const id = req.provider;
  if (!/^[a-z][a-z0-9_-]{1,63}$/.test(id) || id in Object.prototype || known.some(p=>p.id===id))
    throw Error('Elige un identificador nuevo en minúsculas');
  let url;
  try {url=new URL(req.url);} catch {throw Error('URL no válida');}
  if (!['https:','http:'].includes(url.protocol) || url.username || url.password || url.search || url.hash)
    throw Error('Introduce la URL base sin incluir la clave');
  const ids = [...new Set(String(req.models||'').split(/[,\n]/).map(s=>s.trim()).filter(Boolean))];
  if (!ids.length || ids.length>100 || ids.some(s=>s.length>200)) throw Error('Indica los modelos del proveedor');
  const api=req.api;
  if(!['openai-completions','openai-responses','anthropic-messages','google-generative-ai'].includes(api)) throw Error('API no compatible');
  if (url.protocol==='http:' && req.key && !['localhost','127.0.0.1','[::1]'].includes(url.hostname))
    throw Error('Usa HTTPS para enviar una clave a otro equipo');
  const models = existsSync(path) ? JSON.parse(readFileSync(path)) : {};
  models.providers ??= {};
  if(Object.hasOwn(models.providers,id)) throw Error('Ese proveedor ya existe');
  const key = req.key ? validateKey(req.key) : 'local';
  models.providers[id] = {baseUrl:url.href.replace(/\/$/,''),api,models:ids.map(id=>({id,reasoning:!!req.reasoning}))};
  const tmp=path+'.pi-mobile.tmp';
  writeFileSync(tmp,JSON.stringify(models,null,2)+'\n',{mode:0o600});
  auth.set(id,{type:'api_key',key});
  credentials(auth);
  try { renameSync(tmp,path); } catch(e) {auth.remove(id);throw e;}
}

function cancel(ws) {
  ws.oauth?.stop();
  ws.oauth=null;
}

export async function oauthLogin(ws,auth,provider) {
  if(ws.oauth) throw Error('Ya hay una autorización en curso');
  const controller = new AbortController();
  const send = data => ws.deliver({type:'oauth',provider,...data});
  const flow = ws.oauth = {
    stop:()=>{controller.abort();flow.reject?.(Error('Cancelado'));},
    answer:value=>{
      if(!flow.resolve || typeof value!=='string' || !value || value.length>16000) throw Error('No hay una solicitud pendiente');
      flow.resolve(value);
      flow.resolve=flow.reject=null;
    }
  };
  const timeout=setTimeout(()=>flow.stop(),600000);
  const wait = ()=>new Promise((resolve,reject)=>{flow.resolve=resolve;flow.reject=reject;});
  let manual;
  try {
    await auth.login(provider,{
      signal:controller.signal,
      onAuth:info=>send({url:info.url,message:info.instructions,manual:true}),
      onDeviceCode:info=>send({url:info.verificationUri,code:info.userCode}),
      onPrompt:prompt=>{send({message:prompt.message,manual:true});return wait();},
      onManualCodeInput:()=> manual ??= wait(),
      onProgress:message=>send({progress:String(message).slice(0,320)}),
      onSelect:prompt=>{send({message:prompt.message,options:prompt.options.map(({id,label})=>({id,label}))});return wait();}
    });
    credentials(auth);
  } catch {
    throw Error(controller.signal.aborted?'Autorización cancelada':'Pi no pudo completar la autorización. Comprueba el código o vuelve a intentarlo.');
  } finally {
    clearTimeout(timeout);
    if(ws.oauth===flow) ws.oauth=null;
  }
}
export const adminActions = new Set(['admin','preference','provider_key','provider_add','provider_logout','oauth_begin','oauth_answer','oauth_cancel']);
export function detachAdmin(ws) {cancel(ws);}
export async function admin(config,ws,req) {
  if (req.type==='oauth_cancel') {cancel(ws);return;}
  if (req.type==='oauth_answer') {
    if(!ws.oauth) throw Error('La autorización ha caducado');
    ws.oauth.answer(req.value);
    return;
  }
  const {AuthStorage,ModelRegistry,FileSettingsStorage,commands}=await (config.sdk ??= sdk(config));
  const path=join(config.agentDir,'models.json');
  const auth=AuthStorage.create(join(config.agentDir,'auth.json'));
  credentials(auth);
  const storage=new FileSettingsStorage(config.projects[ws.session?.project]||process.cwd(),config.agentDir);
  const registry=ModelRegistry.create(auth,path);
  const known=providers(auth,registry);
  const id=req.provider;
  const item=known.find(p=>p.id===id);
  if (req.type==='preference') changePreference(storage,req);
  if (req.type==='provider_add') createCustom(path,auth,req,known);
  if (req.type==='provider_key') {
    if (!item?.api) throw Error('Elige un proveedor con clave de API');
    auth.set(id,{type:'api_key',key:validateKey(req.key)});
  }
  if (req.type==='provider_logout') {
    if (!item?.stored) throw Error('Pi no tiene credenciales guardadas para este proveedor');
    auth.logout(id);
  }
  if (req.type==='oauth_begin') {
    if (!item?.oauth) throw Error('Proveedor OAuth no válido');
    await oauthLogin(ws,auth,id);
  }
  credentials(auth);
  auth.reload();
  const fresh = new Set(['admin','preference']).has(req.type) ? registry : ModelRegistry.create(auth,path);
  ws.deliver({type:'admin',action:req.type,providers:providers(auth,fresh),
    preferences:preferences(storage),commands:commands.map(({name,description})=>({name,description}))});
}
