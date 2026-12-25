import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { createInterface } from 'node:readline';
import { once } from 'node:events';

const DATA=1, FINISH=2, CANCEL=3, PRECISE=4;
let worker, pending, owner;
let barrier=Promise.resolve();
const busy = () => Error('Hay otra transcripción en curso');

function start(python, turbo=false) {
  const proc=spawn(python,[fileURLToPath(new URL('./voice.py',import.meta.url)),...(turbo?['--turbo']:[])],{
    env:{...process.env,HF_HUB_OFFLINE:'1',OMP_NUM_THREADS:'2',OPENBLAS_NUM_THREADS:'1'},
    stdio:['pipe','pipe','inherit']
  });
  worker=proc;
  function failed() {
    if(worker!==proc) return;
    worker=null;
    clearTimeout(pending?.timer);
    pending?.reject(Error('El motor de voz se ha detenido. Vuelve a grabar.'));
    pending=null;
    if (owner?.abort) owner.abort('El motor de voz se ha detenido');
  }
  proc.on('error',failed);
  proc.stdin.on('error',()=>proc.kill());
  proc.on('close',failed);
  createInterface({input:proc.stdout}).on('line',line=>{
    if(proc!==worker || !pending) return;
    const job=pending;
    pending=null;
    clearTimeout(job.timer);
    let result;
    try { result=JSON.parse(line); } catch {}
    if(typeof result?.text!=='string') job.reject(Error('No se pudo transcribir el audio'));
    else job.resolve(result.text);
  });
}

export function warmVoice(python) { if(python && !worker) start(python); }
export function stopVoice() { worker?.kill(); }

function packet(op, audio=Buffer.alloc(0)) {
  const proc=worker;
  if (!proc || pending) return Promise.reject(busy());
  return new Promise((resolve,reject)=>{
    pending={resolve,reject,timer:setTimeout(()=>proc.kill('SIGKILL'),op===PRECISE?480000:90000)};
    const header=Buffer.alloc(4);
    header.writeUInt32LE(op*0x1000000+audio.length);
    proc.stdin.write(header);
    if(audio.length) proc.stdin.write(audio);
  });
}

async function unload() {
  if (!worker) return;
  const exited=once(worker,'close');
  worker.kill();
  await exited;
}

export async function transcribe(python,audio,precise=false) {
  if (owner) throw busy();
  if (audio.length < 8000 || audio.length > 3840000 || audio.length % 2) throw Error('Audio no válido');
  owner={};
  try {
    await barrier;
    // Never load Turbo on top of the resident recognizer.
    if (precise) { await unload(); start(python,true); }
    else warmVoice(python);
    const text=await packet(precise?PRECISE:0,audio);
    if (!text) throw Error('No se ha detectado voz. Vuelve a grabar.');
    return text;
  } finally {
    if (precise) await unload();
    owner=null;
  }
}

// A streaming request owns the worker until FINISH or CANCEL is acknowledged.
// The socket never supplies another client's request handle or a Python opcode.
export function voiceStream(python, ws, msg) {
  const {request,op,index,session}=msg;
  if (!python || !ws.session || ws.session.id!==session || typeof request!=='string' ||
      !/^[\da-f-]{36}$/i.test(request)) throw Error('Petición de voz no válida');
  let job=ws.speech;
  if (op==='cancel') {
    if (job?.id===request) job.abort();
    return;
  }
  if (job && job.id!==request) throw busy();
  let audio;
  if (op==='data' && typeof msg.pcm==='string' && msg.pcm.length<=27308) {
    audio=Buffer.from(msg.pcm,'base64');
    if (audio.length<256 || audio.length>20480 || audio.length%2 || audio.toString('base64')!==msg.pcm) audio=null;
  }
  if (index!==(job?.next??0) || job?.ending || (op==='finish' ? !job || job.total<8000 : !audio)) {
    job?.abort();
    throw Error('Secuencia de audio no válida');
  }
  if (!job) {
    if (owner) throw busy();
    if (!['call','dictation'].includes(msg.mode)) throw Error('Modo de voz no válido');
    const target=ws.session;
    job=owner=ws.speech={id:request,next:0,total:0,backlog:0,queue:barrier,
      limit:msg.mode==='call'?1920000:3840000};
    const deliver=data=>{
      if (ws.session===target && ws.speech===job) ws.deliver({session,request,...data});
    };
    job.release=()=>{
      clearTimeout(job.timer);
      if (ws.speech===job) ws.speech=null;
      if (owner===job) owner=null;
    };
    job.abort=error=>{
      if (job.cancelled) return;
      job.cancelled=true;
      if (error) deliver({type:'error',action:'voice_stream',error});
      job.release();
      // Chain a reset behind any outstanding Python reply, before the next utterance.
      if (worker) barrier=job.queue.then(()=>packet(CANCEL)).catch(()=>unload());
    };
    job.result=(text,final)=>{
      if (final || (text && text!==job.last)) deliver({type:'voice_result',text,final});
      job.last=text;
      if (final) job.release();
    };
  }
  job.next++;
  job.ending=op==='finish';
  job.total+=audio?.length??0;
  job.backlog+=audio?.length??0;
  if (job.total>job.limit || job.backlog>160000) return job.abort('El transcriptor no sigue el ritmo');
  clearTimeout(job.timer);
  job.timer=setTimeout(()=>job.abort('Se agotó el tiempo de voz'),15000).unref();
  job.queue=job.queue.then(async()=>{
    if (job.cancelled) return;
    warmVoice(python);
    const text=await packet(audio?DATA:FINISH,audio);
    job.backlog-=audio?.length??0;
    if (!job.cancelled) job.result(text,!audio);
  }).catch(e=>job.abort(e.message));
}
