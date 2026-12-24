import {constants,readFileSync,writeFileSync,renameSync,rmSync} from 'node:fs';
import {open,opendir,realpath,access,mkdir} from 'node:fs/promises';
import {homedir} from 'node:os';
import {join,resolve,basename,dirname,isAbsolute} from 'node:path';
import {randomUUID} from 'node:crypto';
import {sensitive} from './files.mjs';

const invalid='Elige una carpeta accesible del servidor.';
const changed='La carpeta ha cambiado. Actualiza el listado antes de continuar.';
const controls=/[\p{Cc}\p{Cf}]/u;
const protectedPath=path=>sensitive(path) || /^\/(proc|sys|dev)(\/|$)/.test(path);
const findProject=(projects,path)=>Object.keys(projects).find(name=>projects[name]===path);

function location(value) {
  if(typeof value!=='string' || value.length>4096 || controls.test(value) || value.split('/').includes('..'))
    throw Error(invalid);
  if(value==='~' || value.startsWith('~/')) value=join(homedir(),value.slice(1));
  if(!isAbsolute(value) || protectedPath(resolve(value))) throw Error(invalid);
  return resolve(value);
}

function label(value,project=false) {
  const name=typeof value==='string'?value.trim():'';
  if(!name || ['.','..'].includes(name) || /[/\\]/.test(name) || controls.test(name) ||
     Buffer.byteLength(name)>255 || (project ? (name in Object.prototype || name.length>80) : sensitive(name)))
    throw Error(project?'Elige otro nombre para el proyecto.':'Usa un nombre de carpeta válido sin barras.');
  return name;
}

// A single synchronous read/modify/rename keeps concurrent WebSocket requests
// from losing each other's updates. Never serialize runtime SDK/session state.
function register(config,file,path,name) {
  const existing=findProject(config.projects,path);
  if(existing) return {project:existing,created:false};
  name=label(name,true);
  if(Object.hasOwn(config.projects,name)) throw Error('Ya hay un proyecto con ese nombre. Elige otro.');
  const saved=JSON.parse(readFileSync(file,'utf8'));
  if(JSON.stringify(saved.projects)!==JSON.stringify(config.projects))
    throw Error('La configuración de proyectos cambió fuera de la app. Reinicia el servicio para recargarla.');
  saved.projects[name]=path;
  const tmp=file+'.'+randomUUID()+'.tmp';
  try {
    writeFileSync(tmp,JSON.stringify(saved,null,2)+'\n',{mode:0o600,flag:'wx',flush:true});
    renameSync(tmp,file);
  } finally {rmSync(tmp,{force:true});}
  config.projects[name]=path;
  return {project:name,created:true};
}

async function folderInfo(config,path,fd) {
  const physical='/proc/self/fd/'+fd.fd;
  if(await realpath(physical)!==path) throw Error(changed);
  const info=await fd.stat({bigint:true});
  const stamp=info.dev+':'+info.ino;
  const writable=await access(physical,constants.W_OK|constants.X_OK).then(()=>true,()=>false);
  return {path,stamp,writable,parent:dirname(path),name:basename(path)||'Raíz',
    project:findProject(config.projects,path)};
}

// This picker exposes directory names only. File content is still served by
// the separate project-scoped viewer after the user opens a project.
export async function projectDirectory(config,file,req,current,authorized=()=>true) {
  if(!['browse','mkdir','register'].includes(req.op)) throw Error('Acción de proyecto no disponible.');
  let path=location(req.path);
  try {
    const fd=await open(path,constants.O_RDONLY|constants.O_DIRECTORY|constants.O_NOFOLLOW);
    try {
      await access(path,constants.R_OK|constants.X_OK);
      const info=await folderInfo(config,path,fd);
      if(req.op!=='browse') {
        if(req.stamp!==info.stamp || !authorized()) throw Error(changed);
        if(req.op==='register') return register(config,file,path,req.name);
        const name=label(req.name);
        if(!info.writable) throw Error('No tienes permiso para crear carpetas aquí.');
        if(protectedPath(join(path,name))) throw Error(invalid);
        // Keep the selected parent open so a concurrent rename cannot redirect mkdir.
        await mkdir('/proc/self/fd/'+fd.fd+'/'+name,{mode:0o700});
        path=join(path,name);
      } else {
        const folders=[];
        let truncated=false;
        for await(const entry of await opendir('/proc/self/fd/'+fd.fd)) {
          if(!entry.isDirectory() || controls.test(entry.name) || protectedPath(join(path,entry.name))) continue;
          if(folders.length===2500) {truncated=true;break;}
          folders.push(entry.name);
        }
        const order=new Intl.Collator('es',{numeric:true,sensitivity:'base'});
        folders.sort(order.compare);
        return {...info,folders,truncated,current:config.projects[current],home:homedir()};
      }
    } finally {await fd.close();}
    const child=await projectDirectory(config,file,{op:'browse',path},current,authorized);
    return {...child,made:true};
  } catch(e) {
    if(e.code==='EEXIST') throw Error('Ya existe una carpeta o archivo con ese nombre.');
    if(['EACCES','EPERM','EROFS'].includes(e.code)) throw Error('El usuario del servidor no tiene permiso para esta acción.');
    if(e.code==='ENOSPC' || e.code==='EDQUOT') throw Error('No queda espacio para crear la carpeta o guardar el proyecto.');
    if(e.code || e instanceof SyntaxError) throw Error(invalid);
    throw e;
  }
}
