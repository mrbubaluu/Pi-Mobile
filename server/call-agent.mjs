import { spawn } from 'node:child_process';
import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { request } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { setTimeout as wait } from 'node:timers/promises';

// Keep the fixed prefix cacheable. Each turn has its own input, never another
// caller's history, tools, credentials or a connection to Pi.
const instructions = `You filter speech for Pi, a programmer on a voice call. Never answer the speaker. Output one line.
IGNORAR for noise, fillers, thanks, or speech to other people: family, food and domestic requests.
DUDAR for an incomplete sentence or unintelligible request.
ENVIAR: followed by the cleaned Spanish request for Pi. Keep all questions about progress, instructions, UI changes, follow-ups and corrections, even short ones. Remove fillers and apply explicit self-corrections. Never drop constraints, negations, numbers or file names. Do not invent details.
"Mamá, voy a comer", "pásame el agua", "cierra la ventana que hace frío" -> IGNORAR
"Quiero que añadas un" -> DUDAR
"Qué tal vas" -> ENVIAR: ¿Qué tal vas?
"Cambia el título" -> ENVIAR: Cambia el título.
"eh, que no cambies X, solo revisa Y" -> ENVIAR: No cambies X, solo revisa Y.
"Ponlo rojo, perdón, azul" -> ENVIAR: Ponlo azul.
"Sí, adelante" -> ENVIAR: Sí, adelante.`;

const clarify = {action:'clarify'};
const tokens = s => s.toLowerCase().normalize('NFD').replace(/\p{M}/gu,'').match(/[\p{L}\p{N}_]+/gu) || [];
export function checkDecision(input, choice) {
  const line = choice?.message?.content?.trim();
  if (choice?.finish_reason !== 'stop' || !line) return clarify;
  if (line === 'IGNORAR') return {action:'ignore'};
  const message = /^ENVIAR: ([^\r\n]+)$/.exec(line)?.[1]?.trim();
  if (!message || /^[!\/]/.test(message) || /<\||\|>/.test(message)) return clarify;
  // Reject unsupported additions, lost negatives, identifiers or truncated instructions.
  const source = tokens(input), result = tokens(message);
  if (source.every(w=>/^(eh|ah|mmm|bueno|vale|pues|este|gracias|oye)$/.test(w))) return {action:'ignore'};
  const critical = words => words.filter(w => /\d|_|^(no|nunca|ni|tampoco|sin|solo|excepto|salvo|unicamente)$/.test(w));
  const original = tokens(input.replace(/\bno,?\s+mejor\b/gi,'mejor'));
  if (!result.length || result.some(w=>!source.includes(w)) ||
      (critical(source).join(' ') !== critical(result).join(' ') && critical(original).join(' ') !== critical(result).join(' ')) ||
      /\b(en|el|la|los|las|un|una|de|del|y|que|con|por|para|al)$/i.test(result.at(-1))) return clarify;
  const literals = input.match(/[\w-]+(?:[./][\w-]+)+/g) || [];
  if (literals.some(path=>!message.includes(path))) return clarify;
  return {action:'send', message};
}

function post(socketPath, text, warm=false) {
  const body = JSON.stringify({
    messages:[{role:'system',content:instructions},{role:'user',content:'Voz: '+text}],
    temperature:0, cache_prompt:true, max_tokens:warm ? 1 : 384,
    chat_template_kwargs:{enable_thinking:false},
    grammar:'root ::= "IGNORAR" | "DUDAR" | "ENVIAR: " [^\\n]+ '
  });
  return new Promise((resolve,reject)=>{
    const req=request({socketPath,path:'/v1/chat/completions',method:'POST',agent:false,
      headers:{'Content-Type':'application/json'},signal:AbortSignal.timeout(45000)}, res=>{
      let json='';
      res.setEncoding('utf8');
      res.on('data',chunk=>{json+=chunk;});
      res.on('error',reject);
      res.on('end',()=>{
        if (res.statusCode!==200) return reject(Error('LLM local no disponible'));
        try { resolve(JSON.parse(json).choices[0]); } catch (e) { reject(e); }
      });
    });
    req.on('error',reject);
    req.end(body);
  });
}

/** A single CPU worker shared by independent calls. No TCP listener or remote fallback. */
export class CallAgent {
  constructor(home) {
    this.binary=join(home,'call/llama-b13689/llama-server');
    this.model=join(home,'call/Qwen3-1.7B-Q4_K_M.gguf');
    this.available=existsSync(join(home,'call/enabled')) && existsSync(this.binary) && existsSync(this.model);
  }
  async launch() {
    const dir=mkdtempSync(join(tmpdir(),'pi-call-'));
    const socket=join(dir,'agent.sock');
    const proc=this.proc=spawn(this.binary,['--host',socket,'--offline','--log-disable','--no-webui','--no-slots',
      '-m',this.model,'--reasoning','off','-t','3','-np','1','-c','2048','-b','256','-ub','128',
      '--cache-ram','0','--load-mode','none'],{stdio:'ignore',env:{PATH:process.env.PATH}});
    proc.on('error',()=>{}); // spawn failures also emit close
    proc.once('close',()=>{
      rmSync(dir,{recursive:true,force:true});
      if (this.proc===proc) this.stop();
    });
    for (let n=0;n<150 && this.proc===proc;n++) {
      if (existsSync(socket)) {
        try {
          await post(socket,'Hola',true);
          return socket;
        } catch (e) {
          if (e.name==='AbortError') throw e;
        }
      }
      await wait(100);
    }
    throw Error('No se pudo iniciar el intermediario local');
  }
  prepare() {
    if (!this.available) throw Error('Instala el intermediario local de llamada');
    clearTimeout(this.idle);
    this.idle=setTimeout(()=>this.stop(),300000).unref();
    if (!this.ready) {
      const task=this.launch().catch(e=>{
        if (this.ready===task) this.stop();
        throw e;
      });
      this.ready=task;
    }
    return this.ready;
  }
  async filter(text) {
    if (typeof text!=='string' || !text.trim() || text.length>2400 || /<\||\|>/.test(text)) return clarify;
    if (this.busy) throw Error('El intermediario está ocupado. Repite la petición.');
    this.busy=true;
    try {
      const socket=await this.prepare();
      return checkDecision(text,await post(socket,text));
    } finally { this.busy=false; }
  }
  stop() {
    clearTimeout(this.idle);
    this.proc?.kill();
    this.proc=null;
    this.ready=null;
  }
}
