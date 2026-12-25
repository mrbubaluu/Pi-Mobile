import { Rpc } from './rpc.mjs';
import { NativePi } from './terminal.mjs';
import { localUsage } from './usage.mjs';
import { queryBalance, billingMode } from './admin.mjs';
import { inspectGit } from './git.mjs';
import { inspectFiles } from './files.mjs';
import { once } from 'node:events';
import { Timeline, asText, clip } from './timeline.mjs';
import { promptImages } from './images.mjs';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const select = (value, choices) => {
  if (!choices.includes(value)) throw Error('Opción no válida');
  return value;
};
function string(value, limit=50000) {
  if (typeof value !== 'string' || value.length > limit || !value.trim()) throw Error('Texto no válido');
  return value;
}
const modelInfo = m => m && ({id:m.id, provider:m.provider, name:m.name, reasoning:m.reasoning, input:m.input});
function publicStats({userMessages,assistantMessages,toolCalls,tokens,cost,contextUsage}) {
  return {userMessages,assistantMessages,toolCalls,tokens,cost,contextUsage};
}

export class Session {
  clients = new Set();
  questions = new Map();
  widgets = new Map();
  queued = [];
  changed = Date.now();
  state = {};
  dirty = new Map();
  constructor(config, project, id, registry, onCompletion, saveImage) {
    this.config = config;
    this.project = project;
    this.id = id;
    this.registry = registry;
    this.onCompletion = onCompletion;
    this.saveImage = saveImage;
    this.timeline = new Timeline(row => this.update(row), saveImage);
    this.ready = this.startRpc();
  }
  async startRpc() {
    const {config,project,id,registry}=this;
    try {
      const settings = JSON.parse(readFileSync(join(config.agentDir, 'settings.json')));
      this.state.autoRetry = settings.retry?.enabled ?? true;
      this.state.hideThinking = settings.hideThinkingBlock === true;
    } catch { this.state.autoRetry = true; }
    const rpc = this.rpc = new Rpc(config.pi, config.projects[project], id, config.args, config.agentDir);
    this.rpc.on('event', event => this.handle(event));
    this.rpc.on('closed', error => {
      if (this.rpc!==rpc) return;
      clearTimeout(this.timer);
      clearTimeout(this.statsTimer);
      if(registry.get(this.id)===this) registry.delete(this.id);
      for (const ws of this.clients) {
        ws.deliver({type:'error', error});
        ws.close(1011);
      }
    });
    await this.load();
  }
  async pauseRpc() {
    this.flush();
    clearTimeout(this.statsTimer);
    this.statsTimer=null;
    const rpc=this.rpc;
    this.rpc=null;
    if (!rpc.closed) {
      const end=once(rpc,'closed');
      rpc.close();
      await end;
    }
    this.widgets.clear();
  }
  async restore() {
    this.changing=true;
    this.terminal=null;
    try {
      this.ready=this.startRpc();
      await this.ready;
      this.changing=false;
      this.broadcast(this.snapshot());
    } catch {
      this.changing=false;
      for (const ws of this.clients) ws.close(1011);
    }
  }
  async switchMode(ws,kind) {
    if (this.active || this.rpc.pending.size) throw Error('Espera al final del turno de Pi');
    this.changing=true;
    await this.pauseRpc();
    if (!kind || ws.readyState!==1 || ws.session!==this) return this.restore();
    try {
      this.terminal=new NativePi(this.config,this.project,this.id,ws,async (code,closed)=>{
        await this.restore();
        if(!closed && code) ws.deliver({type:'error',error:'La terminal se cerró con el código '+code});
      },kind);
      this.changing=false;
      this.broadcast(this.status());
    } catch (e) {
      await this.restore();
      throw e;
    }
  }
  get active() {
    return !!(this.terminal || this.state.streaming || this.state.compacting || this.state.bash || this.state.retry || this.questions.size || this.changing || this.sending);
  }
  summary() {
    return {project:this.project, id:this.id, title:this.state.name || this.first || 'Nuevo chat',
      modified:this.changed, active:this.active};
  }
  broadcast(data) {
    for (const ws of this.clients) {
      // Another paired phone can keep reading the chat, but the PTY and
      // keyboard belong only to the device which requested this hand-off.
      if (data.state?.native && this.terminal?.owner!==ws.device) {
        ws.deliver({...data,state:{...data.state,native:false,terminalLocked:true}});
      } else ws.deliver(data);
    }
  }
  status() {
    return {type:'state', state:{...this.state, ...this.summary(), native:!!this.terminal, queued:this.queued,
      terminalKind:this.terminal?.kind,widgets:[...this.widgets.values()]}, questions:[...this.questions.values()]};
  }
  snapshot() {
    return {...this.status(), type:'snapshot', ...this.timeline.page(), commands:this.commands};
  }
  async load() {
    const [s, {messages}, {commands}, {levels},stats] = await Promise.all([
      this.rpc.call('get_state'), this.rpc.call('get_messages'), this.rpc.call('get_commands'),this.rpc.call('get_available_thinking_levels'),
      this.rpc.call('get_session_stats').then(publicStats).catch(()=>undefined)
    ]);
    if (s.sessionId !== this.id) {
      this.registry.delete(this.id);
      this.id = s.sessionId;
      this.registry.set(this.id, this);
    }
    const billing=await billingMode(this.config,s.model?.provider);
    this.state = {...this.state, name:s.sessionName, model:modelInfo(s.model), levels, level:s.thinkingLevel,stats,billing,
      streaming:s.isStreaming, compacting:s.isCompacting, auto:s.autoCompactionEnabled,
      steering:s.steeringMode, follow:s.followUpMode};
    this.commands = commands.map(({name,description,source})=>({name,description,source}));
    this.first = '';
    this.dirty.clear();
    this.timeline = new Timeline(row => {
      if (!this.first && row.role === 'user') this.first = row.text.slice(0,100);
    }, this.saveImage);
    for (const m of messages) this.timeline.message(m);
    this.timeline.onRow = row => this.update(row);
  }
  update(row) {
    this.changed = Date.now();
    if (!this.first && row.role === 'user') this.first = row.text.slice(0,100);
    this.dirty.set(row.id, row);
    // Fold rapid token deltas into small batches, preserving tool and message order.
    this.timer ??= setTimeout(()=>this.flush(), 55);
  }
  flush() {
    clearTimeout(this.timer);
    this.timer = null;
    if (this.dirty.size) this.broadcast({type:'patch', rows:[...this.dirty.values()]});
    this.dirty.clear();
  }
  scheduleStats() {
    if(!this.rpc || this.statsTimer) return;
    const rpc=this.rpc;
    const state=this.state;
    this.statsTimer=setTimeout(async()=>{
      this.statsTimer=null;
      if(this.rpc!==rpc || this.state!==state || rpc.closed) return;
      try {
        const stats=await rpc.call('get_session_stats');
        if(this.rpc!==rpc || this.state!==state || stats.sessionId!==this.id) return;
        state.stats=publicStats(stats);
        this.broadcast(this.status());
      } catch { /* Optional display data must not interrupt a turn. */ }
    },180);
  }
  handle(e) {
    const s = this.state;
    this.timeline.event(e);
    switch (e.type) {
      case 'agent_start':
        if (!s.streaming) this.finalReply = null;
        s.streaming = true;
        break;
      case 'agent_end':
        if (!e.parentToolCallId) this.finalReply = e.messages?.findLast(m => m.role === 'assistant');
        this.flush(); return;
      case 'message_end': case 'turn_end': this.scheduleStats(); return;
      case 'agent_settled': {
        const completed = !e.parentToolCallId && (s.streaming || s.retry);
        s.streaming=false; s.retry=null; this.flush(); this.scheduleStats();
        if (completed) {
          const msg = this.finalReply;
          const status = e.aborted ? 'aborted' : msg?.stopReason === 'error' ? 'error' : 'done';
          this.finalReply = null;
          this.onCompletion?.(this.summary(), {status, text:asText(msg?.content) || msg?.errorMessage});
        }
        break;
      }
      case 'session_info_changed': s.name=e.name;break;
      case 'thinking_level_changed': s.level=e.level;break;
      case 'summarization_retry_scheduled': s.retry='Reintento de resumen '+e.attempt+'/'+e.maxAttempts;break;
      case 'summarization_retry_finished': s.retry=null;break;
      case 'compaction_start': s.compacting = true; break;
      case 'compaction_end':
        s.compacting = false;
        this.scheduleStats();
        if (e.errorMessage) this.broadcast({type:'error',error:e.errorMessage});
        break;
      case 'auto_retry_start': s.retry = 'Reintento ' + e.attempt + '/' + e.maxAttempts; break;
      case 'auto_retry_end': s.retry = null; break;
      case 'queue_update':
        this.queued = [...e.steering.map(x=>'Redirigir · '+x), ...e.followUp.map(x=>'Después · '+x)];
        break;
      case 'extension_error': this.broadcast({type:'error', error:e.error}); return;
      case 'extension_ui_request': {
        if (['select','confirm','input','editor'].includes(e.method)) {
          this.questions.set(e.id, e);
          if (e.timeout) setTimeout(()=>{
            if (this.questions.delete(e.id)) this.broadcast(this.status());
          }, e.timeout).unref();
        } else if (e.method === 'setStatus' || e.method === 'setWidget') {
          const key = e.statusKey || e.widgetKey;
          const val = e.statusText || e.widgetLines?.join('\n');
          if (val) this.widgets.set(key,clip(val)); else this.widgets.delete(key);
        } else if (e.method === 'setTitle') s.extensionTitle = e.title;
        else if (e.method === 'set_editor_text') this.broadcast({type:'draft',text:e.text});
        else if (e.method === 'notify') this.broadcast({type:'notice',text:e.message});
        break;
      }
      default: return;
    }
    this.broadcast(this.status());
  }
  async run(req, ws, uploads) {
    const {type} = req;
    if (this.terminal) return this.terminal.input(ws,req);
    if (type==='terminal_open') return this.switchMode(ws,select(req.kind??'pi',['pi','shell']));
    if (type==='reload_pi') return this.switchMode(ws,null);
    const call = (fields={})=>this.rpc.call(type, fields);
    const reply = data => { if (ws.session === this) ws.deliver({type,...data}); };
    const mode = () => select(req.mode, ['all','one-at-a-time']);
    const s = this.state;
    if (this.changing && type !== 'extension_ui_response') throw Error('Espera al cambio de sesión');
    switch (type) {
      case 'workspace': {
        if(ws.inspecting) throw Error('Hay otra consulta del proyecto en curso.');
        ws.inspecting=true;
        const path=this.config.projects[this.project];
        const writable=()=>ws.readyState===1 && ws.authenticated && ws.session===this &&
          ![...this.registry.values()].some(session=>session.project===this.project && session.active);
        try {
          const result=['list','read'].includes(req.op)
            ? await inspectFiles(path,req) : await inspectGit(path,req,writable);
          if(JSON.stringify(result).length>1800000) throw Error('La vista supera el tamaño máximo.');
          reply({request:req.request,session:this.id,result});
        } finally {ws.inspecting=false;}
        return;
      }
      case 'older': reply(this.timeline.page(req.before)); return;
      case 'prompt': {
        if (this.sending) throw Error('Espera a que termine el envío anterior');
        const images = promptImages(req.images);
        const paths = uploads.paths(req.files,this.id,ws.device);
        const attached = images.length || paths.length;
        const text = attached && req.message === '' ? '' : string(req.message);
        if (images.length && !s.model?.input?.includes('image')) throw Error('El modelo activo no admite imágenes');
        if (attached && /^[!/]/.test(text.trimStart())) throw Error('Envía el comando y los adjuntos por separado');
        const message = paths.length ? [text,'Archivos adjuntos (rutas en el servidor):',
          ...paths.map(path=>'- '+JSON.stringify(path))].filter(Boolean).join('\n') : text;
        const streamingBehavior = select(req.mode, ['steer','followUp']);
        this.sending = true;
        try {
          await call({message, streamingBehavior, ...(images.length ? {images} : {})});
          reply({request:req.request});
        } finally { this.sending = false; }
        break;
      }
      case 'extension_ui_response': {
        const q = this.questions.get(req.id);
        if (!q) throw Error('La solicitud ha caducado');
        const result = req.cancelled ? {cancelled:true} :
          q.method === 'confirm' ? {confirmed:req.confirmed === true} :
          {value:q.method === 'select' ? select(req.value,q.options) : String(req.value ?? '')};
        this.rpc.write({type, id:req.id, ...result});
        this.questions.delete(req.id);
        break;
      }
      case 'clear_queue': {
        const {steering,followUp}=await call();
        reply({messages:[...steering,...followUp]});
        return;
      }
      case 'abort': case 'abort_bash': case 'abort_retry':
        await call();
        if (type === 'abort') this.questions.clear();
        break;
      case 'get_available_models': reply({models:(await call()).models.map(modelInfo)}); return;
      case 'set_model':
        s.model = modelInfo(await call({provider:string(req.provider,200),modelId:string(req.modelId,512)}));
        s.billing=await billingMode(this.config,s.model.provider);
        this.scheduleStats();
        s.levels = (await this.rpc.call('get_available_thinking_levels')).levels;
        s.level = (await this.rpc.call('get_state')).thinkingLevel;
        break;
      case 'set_thinking_level':
        await call({level:select(req.level,s.levels)});
        s.level = (await this.rpc.call('get_state')).thinkingLevel;
        break;
      case 'set_session_name': await call({name:string(req.name,100)}); s.name = req.name; break;
      case 'set_steering_mode': await call({mode:mode()}); s.steering = req.mode; break;
      case 'set_follow_up_mode': await call({mode:mode()}); s.follow = req.mode; break;
      case 'set_auto_compaction': await call({enabled:!!req.enabled}); s.auto = !!req.enabled; break;
      case 'set_auto_retry': await call({enabled:!!req.enabled}); s.autoRetry = !!req.enabled; break;
      case 'get_session_stats': {
        const stats=await call();
        if(stats.sessionId!==this.id || s!==this.state) return;
        s.stats=publicStats(stats);
        reply({stats:s.stats});
        return;
      }
      case 'provider_usage': {
        const rpc=this.rpc;
        const {model}=await rpc.call('get_state');
        if(!model) throw Error('Selecciona un modelo en Pi');
        const {entries}=await rpc.call('get_entries');
        const account=await queryBalance(this.config,model);
        if(this.rpc!==rpc || this.state.model?.provider!==model.provider) throw Error('Ha cambiado el proveedor. Actualiza la consulta.');
        reply({provider:model.provider,model:model.id,account,local:localUsage(entries,model.provider),at:Date.now()});
        return;
      }
      case 'get_tree': {
        const {tree,leafId} = await call();
        const pending = tree.map(node=>({node,depth:0})).reverse();
        const entries = [];
        while (pending.length) {
          const {node,depth} = pending.pop();
          const {entry,children,label} = node;
          const m = entry.message;
          const preview = m?.command || asText(m?.content ?? entry.summary) ||
            m?.content?.find?.(c=>c.type === 'toolCall')?.name || entry.name || entry.type;
          entries.push({id:entry.id,depth,role:m?.role || entry.type,
            text:clip(label || preview,240),current:leafId === entry.id});
          for (let i=children.length-1;i>=0;i--) {
            pending.push({node:children[i],depth:depth+Number(children.length>1)});
          }
        }
        reply({entries:entries.slice(-1000)});
        return;
      }
      case 'get_fork_messages': reply(await call()); return;
      case 'export_html': reply(await call()); return;
      case 'bash': {
        if (this.active) throw Error('Espera a que termine el turno actual');
        const command = string(req.command);
        s.bash = true;
        this.broadcast(this.status());
        this.timeline.startBash(command);
        try {
          const result = await call({command,excludeFromContext:!!req.exclude});
          this.timeline.message({role:'bashExecution',command,...result});
        } catch (e) {
          this.timeline.message({role:'bashExecution',command,output:e.message,exitCode:1});
          throw e;
        } finally { s.bash = false; this.flush(); this.scheduleStats(); this.broadcast(this.status()); }
        break;
      }
      case 'compact': case 'clone': case 'fork': {
        if (this.active) throw Error('Espera a que termine el turno actual');
        this.changing = true;
        let result;
        try {
          result = await call(type === 'fork' ? {entryId:string(req.entryId,100)} :
            type === 'compact' && req.instructions ? {customInstructions:string(req.instructions)} : {});
          if (result?.cancelled) throw Error('Operación cancelada');
          await this.load();
        } finally { this.changing = false; }
        this.broadcast(this.snapshot());
        if (type === 'fork') ws.deliver({type:'draft',text:result.text});
        return;
      }
      default: throw Error('Acción no disponible');
    }
    this.broadcast(this.status());
  }
}
