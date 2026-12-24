import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { createInterface } from 'node:readline';
let worker, pending;

function start(python) {
  const proc=spawn(python,[fileURLToPath(new URL('./voice.py',import.meta.url)),'--warm'],{
    env:{...process.env,HF_HUB_OFFLINE:'1',OMP_NUM_THREADS:'3',OPENBLAS_NUM_THREADS:'1'},
    stdio:['pipe','pipe','inherit']
  });
  worker=proc;
  function failed() {
    if(worker!==proc) return;
    worker=null;
    clearTimeout(pending?.timer);
    pending?.reject(Error('El motor de voz se ha detenido. Vuelve a grabar.'));
    pending=null;
  }
  proc.on('error',failed);
  proc.stdin.on('error',failed);
  proc.on('close',failed);
  createInterface({input:proc.stdout}).on('line',line=>{
    if(proc!==worker || !pending) return;
    const job=pending;
    pending=null;
    clearTimeout(job.timer);
    let response;
    try {response=JSON.parse(line);} catch {}
    if(!response || response.error) job.reject(Error('No se pudo transcribir el audio'));
    else if(!response.text) job.reject(Error('No se ha detectado voz. Vuelve a grabar.'));
    else job.resolve(response.text);
  });
}
export function warmVoice(python) { if(python && !worker) start(python); }
export function stopVoice() { worker?.kill(); }
export async function transcribe(python,audio,precise=false) {
  if (pending) throw Error('Hay otra transcripción en curso');
  if (audio.length < 8000 || audio.length > 3840000 || audio.length % 2) throw Error('Audio no válido');
  warmVoice(python);
  return new Promise((resolve,reject)=>{
    pending={resolve,reject,timer:setTimeout(()=>worker?.kill('SIGKILL'),480000)};
    const header=Buffer.alloc(4);
    header.writeUInt32LE(audio.length+(precise?0x80000000:0));
    worker.stdin.write(header);
    worker.stdin.write(audio);
  });
}
