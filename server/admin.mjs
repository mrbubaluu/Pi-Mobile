import { dirname, join } from 'node:path';
import { realpathSync, readFileSync, existsSync, writeFileSync, renameSync, unlinkSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { pathToFileURL } from 'node:url';
import { changePreference, preferences } from './preferences.mjs';
import { accountUsage } from './usage.mjs';

// Load the very same Pi distribution as the configured CLI, including its provider registry.
async function sdk(config) {
  const bin = config.pi.includes('/') ? config.pi : execFileSync('which',[config.pi],{encoding:'utf8'}).trim();
  let root=dirname(realpathSync(bin));
  while (root!==dirname(root)) {
    const file=join(root,'package.json');
    if(existsSync(file) && JSON.parse(readFileSync(file)).name==='@earendil-works/pi-coding-agent') break;
    root=dirname(root);
  }
  if(root===dirname(root)) throw Error('Se necesita Pi instalado mediante npm');
  const version=JSON.parse(readFileSync(join(root,'package.json'))).version;
  const module=file=>import(pathToFileURL(join(root,'dist','core',file)));
  const [{AuthStorage},{ModelRuntime},{FileSettingsStorage},{BUILTIN_SLASH_COMMANDS}]=await Promise.all([
    module('auth-storage.js'),module('model-runtime.js'),module('settings-manager.js'),module('slash-commands.js')
  ]);
  return {AuthStorage,ModelRuntime,FileSettingsStorage,commands:BUILTIN_SLASH_COMMANDS,version};
}
async function providers(runtime) {
  const stored=new Set((await runtime.listCredentials()).map(x=>x.providerId));
  const known=new Set([...runtime.getProviders().map(p=>p.id),...stored]);
  return [...known].map(id=>{
    const provider=runtime.getProvider(id);
    return {id,name:provider?.name || id,stored:stored.has(id),source:runtime.getProviderAuthStatus(id).source,
      oauth:!!provider?.auth.oauth,api:!!provider?.auth.apiKey?.login};
  }).sort((a,b)=>Number(b.stored)-Number(a.stored)||a.name.localeCompare(b.name));
}
// Pi knows which OAuth integrations are subscriptions. Resolving a billing
// label must never issue an account request or refresh an access token.
export async function billingMode(config,provider) {
  if(!provider) return 'unknown';
  let runtime;
  try {
    const {AuthStorage,ModelRuntime}=await (config.sdk ??= sdk(config));
    const credentials=AuthStorage.create(join(config.agentDir,'auth.json'));
    runtime=await ModelRuntime.create({credentials,modelsPath:join(config.agentDir,'models.json'),
      allowModelNetwork:false,refreshOnCreate:false});
    const stored=await credentials.read(provider);
    if(stored?.type==='oauth' && runtime.getProvider(provider)?.auth.oauth?.isSubscription) return 'subscription';
    return stored?.type==='api_key' || runtime.hasConfiguredAuth(provider)?'api':'unknown';
  } catch {return 'unknown';}
  finally {await runtime?.dispose();}
}
export async function queryBalance(config,model) {
  const {AuthStorage,ModelRuntime}=await (config.sdk ??= sdk(config));
  const credentials=AuthStorage.create(join(config.agentDir,'auth.json'));
  let runtime;
  try {
    return await accountUsage(model.provider,model.baseUrl,async()=>{
      runtime=await ModelRuntime.create({credentials,modelsPath:join(config.agentDir,'models.json'),
        allowModelNetwork:false,refreshOnCreate:false});
      const {auth}=(await runtime.getAuth(model.provider,{signal:AbortSignal.timeout(8000)}))||{};
      if(model.provider!=='openai-codex') return auth;
      const stored=await credentials.read(model.provider);
      if(stored?.type!=='oauth') return;
      return {...auth,accountId:stored.accountId};
    });
  } finally {await runtime?.dispose();}
}
function validateKey(key) {
  if (typeof key!=='string' || !key.trim() || key.length>8192 || /[\r\n\0]/.test(key) || key.trim().startsWith('!'))
    throw Error('Introduce una clave de API válida');
  return key.trim();
}
async function createCustom(path,auth,req,known) {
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
  writeFileSync(tmp,JSON.stringify(models,null,2)+'\n',{mode:0o600,flag:'wx'});
  try {
    await auth.modify(id,async old=>{
      if(old) throw Error('Ese proveedor ya existe');
      return {type:'api_key',key};
    });
    try { renameSync(tmp,path); } catch(e) {await auth.delete(id);throw e;}
  } finally { if(existsSync(tmp)) unlinkSync(tmp); }
}

function cancel(ws) {
  ws.oauth?.stop();
  ws.oauth=null;
}

export async function oauthLogin(ws,runtime,provider) {
  if(ws.oauth) throw Error('Ya hay una autorización en curso');
  const controller=new AbortController();
  const send=data=>ws.deliver({type:'oauth',provider,...data});
  const flow=ws.oauth={
    stop:()=>controller.abort(),
    answer:value=>{
      if(!flow.resolve || typeof value!=='string' || !value || value.length>16000) throw Error('No hay una solicitud pendiente');
      flow.resolve(value);
    }
  };
  const timeout=setTimeout(flow.stop,600000);
  try {
    await runtime.login(provider,'oauth',{
      signal:controller.signal,
      notify(event) {
        if(event.type==='auth_url') send({url:event.url,message:event.instructions,manual:false,options:[]});
        else if(event.type==='device_code') send({url:event.verificationUri,code:event.userCode,manual:false,options:[]});
        else send({progress:String(event.message || '').slice(0,320)});
      },
      prompt(info) {
        const signal=info.signal?AbortSignal.any([controller.signal,info.signal]):controller.signal;
        return new Promise((resolve,reject)=>{
          signal.throwIfAborted();
          const options=info.type==='select'?info.options.map(({label,id})=>({label,id})):[];
          const finish=()=>{
            signal.removeEventListener('abort',cancelPrompt);
            flow.resolve=null;
          };
          const cancelPrompt=()=>{finish();reject(Error('Cancelado'));};
          signal.addEventListener('abort',cancelPrompt,{once:true});
          flow.resolve=value=>{
            if(options.length && !options.some(o=>o.id===value)) throw Error('Opción no válida');
            finish();
            resolve(value);
          };
          send({message:info.message,options,manual:info.type!=='select'});
        });
      }
    });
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
  const {AuthStorage,ModelRuntime,FileSettingsStorage,commands,version}=await (config.sdk ??= sdk(config));
  const path=join(config.agentDir,'models.json');
  const auth=AuthStorage.create(join(config.agentDir,'auth.json'));
  const storage=new FileSettingsStorage(config.projects[ws.session?.project]||process.cwd(),config.agentDir);
  const create=()=>ModelRuntime.create({credentials:auth,modelsPath:path,allowModelNetwork:false});
  let runtime=await create();
  try {
    const known=await providers(runtime);
    const id=req.provider;
    const item=known.find(p=>p.id===id);
    switch(req.type) {
      case 'preference': changePreference(storage,req);break;
      case 'provider_add': await createCustom(path,auth,req,known);break;
      case 'provider_key': {
        if(!item?.api) throw Error('Elige un proveedor con clave de API');
        const key=validateKey(req.key);
        await auth.modify(id,async old=>({type:'api_key',key,...(old?.type==='api_key' && old.env?{env:old.env}:{})}));
        break;
      }
      case 'provider_logout':
        if(!item?.stored) throw Error('Pi no tiene credenciales guardadas para este proveedor');
        await runtime.logout(id);
        break;
      case 'oauth_begin':
        if(!item?.oauth) throw Error('Proveedor OAuth no válido');
        await oauthLogin(ws,runtime,id);
        break;
    }
    const changed=!['admin','preference'].includes(req.type);
    if(changed) {
      await runtime.dispose();
      runtime=await create();
    }
    ws.deliver({type:'admin',action:req.type,version,providers:changed?await providers(runtime):known,
      preferences:preferences(storage),commands:commands.map(({name,description})=>({name,description}))});
  } finally {await runtime.dispose();}
}
