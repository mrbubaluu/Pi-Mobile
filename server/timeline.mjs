import { stripVTControlCharacters } from 'node:util';

export function clip(s, size = 32000) {
  const clean = stripVTControlCharacters(String(s ?? ''));
  if (clean.length <= size) return clean;
  return clean.slice(0, size / 2) + '\n… [vista recortada] …\n' + clean.slice(-size / 2);
}

export function asText(content) {
  if (!Array.isArray(content)) return clip(content);
  return clip(content.map(b => b.type === 'text' ? b.text : b.type === 'image' ? '[Imagen]' : '').join(''));
}

export class Timeline {
  rows = new Map();
  actions = new Map();
  serial = 0;
  draft = '';
  blocks = new Map();
  shell = null;
  constructor(onRow, saveImage) { this.onRow = onRow; this.saveImage = saveImage; }
  images(content) {
    if (!this.saveImage || !Array.isArray(content)) return [];
    return content.filter(b=>b.type === 'image').slice(0,4).map(this.saveImage).filter(Boolean);
  }
  put(row) {
    const next = { ...this.rows.get(row.id), ...row };
    this.rows.set(row.id, next);
    this.onRow(next);
  }
  tool(id, name, args, result, failed, running) {
    const call = this.actions.get(id);
    const input = args || call?.arguments;
    const changes = result?.details?.diff;
    this.put({
      id: 'tool:' + id, role:'tool', title:name || call?.name || 'Herramienta',
      args: clip(input ? JSON.stringify(input, null, 2) : this.rows.get('tool:' + id)?.args),
      text: clip(asText(result?.content) + (changes ? '\n' + changes : '')),
      failed: !!failed, running, ...(running ? {} : {images:this.images(result?.content)})
    });
  }
  message(m, phase = 'end') {
    const role = m?.role;
    if (!role || role === 'system') return;
    if (role === 'assistant') {
      if (!this.draft) this.draft = String(++this.serial);
      const id = this.draft;
      const blocks = Array.isArray(m.content) ? m.content : [];
      for (const b of blocks) {
        if (b.type === 'toolCall') this.actions.set(b.id, b);
      }
      const thinking = clip(blocks.filter(b=>b.type === 'thinking').map(b=>b.thinking).join('\n'));
      let text = asText(m.content);
      if (m.errorMessage) text += (text ? '\n' : '') + clip(m.errorMessage);
      if (m.stopReason === 'aborted' && !m.errorMessage) text += '\nInterrumpido';
      if (text || thinking || this.rows.has(id)) this.put({ id, role, text, thinking, failed:m.stopReason === 'error',
        running:phase !== 'end', ...(phase === 'end' ? {images:this.images(blocks)} : {}) });
      if (phase === 'end') { this.draft = ''; this.blocks.clear(); }
    } else if (role === 'toolResult') {
      this.tool(m.toolCallId, m.toolName, null, m, m.isError, false);
    } else if (role === 'bashExecution') {
      this.put({ id:this.shell?.id ?? String(++this.serial), role:'tool', title:'Terminal', args:m.command, text:clip(m.output),
        failed:m.exitCode !== 0 || !!m.cancelled, running:false });
      this.shell=null;
    } else if (role !== 'custom' || m.display) {
      this.put({ id:String(++this.serial), role, text:asText(m.content ?? m.summary), title:m.customType,
        images:this.images(m.content) });
    }
  }
  startBash(command) {
    this.shell={id:String(++this.serial),role:'tool',title:'Terminal',args:command,text:'',running:true};
    this.put(this.shell);
  }
  // Pi 1.x only sends the changed content block. End events replace the
  // reconstructed value, including any corrections made by the provider.
  delta(update) {
    if (!update) return;
    const {type,contentIndex:i}=update;
    if (!Number.isInteger(i) || i<0) return;
    if (type==='toolcall_end' && update.toolCall?.id) {
      this.actions.set(update.toolCall.id,update.toolCall);
      return;
    }
    const match=/^(thinking|text)_(delta|end)$/.exec(type);
    if (!match) return;
    const [,kind,phase]=match;
    const value=phase==='end' ? update.content : (this.blocks.get(i)?.[kind] || '')+(update.delta || '');
    if(typeof value!=='string') return;
    this.blocks.set(i,{type:kind,[kind]:value});
    const content=[...this.blocks.keys()].sort((a,b)=>a-b).map(key=>this.blocks.get(key));
    this.message({role:'assistant',content},'update');
  }
  event(e) {
    // Non-assistant messages have identical start and end events.
    if (e.type === 'message_end') this.message(e.message);
    else if (e.type === 'message_update') {
      if (e.message?.role==='assistant') this.message(e.message,'update');
      else this.delta(e.assistantMessageEvent);
    } else if (e.type==='bash_execution_update' && this.shell) {
      this.shell.text=clip(this.shell.text+(e.delta || ''));
      this.put(this.shell);
    }
    else if (e.type.startsWith('tool_execution_')) {
      this.tool(e.toolCallId, e.toolName, e.args, e.result || e.partialResult, e.isError, e.type !== 'tool_execution_end');
    }
  }
  page(before) {
    const rows = [...this.rows.values()];
    const end = before ? rows.findIndex(r=>r.id === before) : rows.length;
    if (end < 0) throw Error('Vuelve a abrir la conversación');
    let start = end, bytes = 0;
    while (start && end - start < 80 && bytes < 500000) {
      bytes += Buffer.byteLength(JSON.stringify(rows[--start]));
    }
    return { rows:rows.slice(start, end), more:start > 0 };
  }
}
