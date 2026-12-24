import {constants} from 'node:fs';
import {open,opendir,realpath} from 'node:fs/promises';
import {join} from 'node:path';

const avoid=new Set(['.git','.ssh','.gnupg','.aws','.config','.pi','auth.json','signing-password','client.properties','id_rsa','id_ed25519']);
const skipSearch=new Set(['node_modules','vendor','dist','build','.gradle','.build','.venv','__pycache__']);
export function sensitive(path) {
  return path.split('/').some(s=>avoid.has(s) || /^\.env(?:$|\.)|\.(?:jks|keystore|p12|pfx|key|pem)$/i.test(s));
}
const maxBytes=256*1024;
const invalid='Ruta no disponible en este proyecto.';

async function resolve(root,path) {
  if(typeof path!=='string' || path.length>4096 || path.includes('\0') ||
    (path && path.split('/').some(s=>!s || s==='.' || s==='..')) || sensitive(path)) throw Error(invalid);
  const target=join(root,path);
  if(await realpath(target)!==target) throw Error(invalid);
  return target;
}

// Read only regular files. Check the open descriptor as well as the original
// path so a concurrent symlink change cannot redirect a read outside the root.
async function textFile(target) {
  const file=await open(target,constants.O_RDONLY|constants.O_NONBLOCK|constants.O_NOFOLLOW);
  try {
    const stat=await file.stat();
    if(!stat.isFile() || await realpath('/proc/self/fd/'+file.fd)!==target) throw Error(invalid);
    const buf=Buffer.alloc(Math.min(stat.size,maxBytes));
    let bytes=0;
    while(bytes<buf.length) {
      const {bytesRead}=await file.read(buf,bytes,buf.length-bytes,bytes);
      if(!bytesRead) break;
      bytes+=bytesRead;
    }
    const chunk=buf.subarray(0,bytes);
    const shortened=stat.size>bytes;
    const info={size:stat.size,modified:stat.mtimeMs,shortened};
    try {
      if(!chunk.includes(0)) return {...info,text:new TextDecoder('utf-8',{fatal:true}).decode(chunk,{stream:shortened})};
    } catch { /* Not UTF-8 */ }
    return {...info,binary:true};
  } finally {await file.close();}
}

export async function inspectFiles(project,req) {
  const root=await realpath(project);
  const path=req.path??'';
  try {
    const target=await resolve(root,path);
    if(req.op==='read') return {path,...await textFile(target)};
    if(req.op!=='list') throw Error(invalid);
    const query=typeof req.query==='string'?req.query.trim().toLowerCase().slice(0,128):'';
    const queue=[path];
    const items=[];
    let visited=0,shortened=false;
    const limit=query?250:1000;
    const deadline=Date.now()+4000;
    scan: for(const dir of queue) {
      const folder=await resolve(root,dir).catch(()=>null);
      if(!folder) continue;
      const listing=await opendir(folder).catch(()=>null);
      if(!listing && dir===path) throw Error(invalid);
      if(!listing) continue;
      for await(const entry of listing) {
        if(++visited>30000 || Date.now()>deadline || items.length>=limit) {shortened=true;break scan;}
        const name=entry.name;
        if(sensitive(name) || (!req.hidden && name.startsWith('.')) || !(entry.isDirectory() || entry.isFile())) continue;
        const rel=dir?dir+'/'+name:name;
        if(query && entry.isDirectory() && !skipSearch.has(name) && queue.length<2000) queue.push(rel);
        if(!query || name.toLowerCase().includes(query)) items.push({name,path:rel,dir:entry.isDirectory()});
      }
    }
    items.sort((a,b)=>Number(b.dir)-Number(a.dir) || a.name.localeCompare(b.name,'es',{numeric:true}));
    return {path,items,shortened};
  } catch(e) {
    throw Error(invalid);
  }
}
