import {execFile} from 'node:child_process';
import {promisify} from 'node:util';
import {createHash} from 'node:crypto';
import {readdir, lstat, realpath} from 'node:fs/promises';
import {join,basename} from 'node:path';
import {sensitive} from './files.mjs';

const execute=promisify(execFile);
const digest=value=>createHash('sha256').update(value).digest('hex');
const writing=new Set();
const patchOptions=['--no-color','--no-ext-diff','--no-textconv','--ignore-submodules=dirty'];
const stale='Git ha cambiado. Actualiza la vista y vuelve a comprobar los cambios.';
const maxFiles=800;
const pageSize=40;
const maxPatch=150000;

// No shell, pager, prompts, arbitrary revisions or path patterns from the client.
async function git(cwd,args,{noIndex=false,preview=false}={}) {
  try {
    const {stdout}=await execute('git',['--no-pager','--no-optional-locks','--literal-pathspecs',
      '-c','core.quotePath=false','-c','core.fsmonitor=false',...args],{
      cwd,encoding:'utf8',timeout:15000,maxBuffer:preview?1024*1024:8*1024*1024,
      env:{...process.env,GIT_TERMINAL_PROMPT:'0',GIT_OPTIONAL_LOCKS:'0',LC_ALL:'C'}
    });
    return stdout;
  } catch(e) {
    if(noIndex && e.code===1) return e.stdout;
    if(e.code==='ERR_CHILD_PROCESS_STDIO_MAXBUFFER') {
      if(preview) return e.stdout;
      throw Error('Este repositorio es demasiado grande para la vista móvil.');
    }
    if(e.code==='ENOENT') throw Error('Instala Git en el servidor y comprueba la carpeta del proyecto.');
    if(e.stderr?.includes('identity unknown')) throw Error('Configura user.name y user.email en el repositorio antes del commit.');
    if(e.stderr?.includes('dubious ownership')) throw Error('Git no confía en el propietario de esta carpeta.');
    if(e.stderr?.includes('index.lock')) throw Error('Git está ocupado. Espera a que termine la otra operación.');
    if(e.killed) throw Error('Git ha tardado demasiado. Actualiza el estado antes de continuar.');
    throw Error('No se pudo completar la operación de Git. Comprueba el repositorio, los permisos y los hooks en la terminal.');
  }
}
async function repositories(project) {
  const root=await realpath(project);
  const hasGit=async path=>{
    const dot=await lstat(join(path,'.git')).catch(()=>null);
    return dot?.isDirectory() || dot?.isFile();
  };
  if(await hasGit(root)) return new Map([['.',root]]);
  const found=new Map();
  const children=await readdir(root,{withFileTypes:true});
  for(const entry of children.sort((a,b)=>a.name.localeCompare(b.name))) {
    if(!entry.isDirectory() || entry.name.startsWith('.')) continue;
    const path=join(root,entry.name);
    if(await hasGit(path)) found.set(entry.name,path);
    if(found.size>=100) break;
  }
  return found;
}

function statusRows(output) {
  const data={branch:'',head:'',ahead:0,behind:0,files:[]};
  const records=output.split('\0');
  for(let i=0;i<records.length;i++) {
    const r=records[i];
    if(!r) continue;
    if(r.startsWith('# branch.')) {
      const [,key,...value]=r.split(' ');
      if(key==='branch.head') data.branch=value[0]==='(detached)'?'HEAD separado':value[0];
      if(key==='branch.oid' && value[0]!=='(initial)') data.head=value[0];
      if(key==='branch.upstream') data.upstream=value[0];
      if(key==='branch.ab') { data.ahead=Number(value[0]); data.behind=Math.abs(Number(value[1])); }
      continue;
    }
    if(r.startsWith('? ')) {data.files.push({path:r.slice(2),work:'?'});continue;}
    const kind=r[0];
    const parts=r.split(' ');
    const [index,work]=parts[1];
    data.files.push({path:parts.slice(kind==='1'?8:kind==='2'?9:10).join(' '),
      old:kind==='2'?records[++i]:undefined, conflict:kind==='u',submodule:parts[2]?.startsWith('S'),
      index:index==='.'?undefined:index,work:work==='.'?undefined:work});
  }
  return data;
}

function stats(raw) {
  const result={added:0,removed:0,binary:0};
  for(const line of raw.split('\0')) {
    const match=/^(\d+|-)\t(\d+|-)\t/.exec(line);
    if(!match) continue;
    if(match[1]==='-') result.binary++;
    else {result.added+=Number(match[1]);result.removed+=Number(match[2]);}
  }
  return result;
}

async function current(cwd) {
  const data=statusRows(await git(cwd,['status','--porcelain=v2','--branch','-z','--untracked-files=all']));
  const index=await git(cwd,['diff','--cached','--raw','-z','--no-abbrev',...patchOptions]);
  data.version=digest(JSON.stringify([data.head,data.branch,index]));
  data.count=data.files.length;
  data.conflicts=data.files.filter(f=>f.conflict).length;
  data.files=data.files.slice(0,maxFiles);
  data.truncated=data.count>data.files.length;
  const gitDir=(await git(cwd,['rev-parse','--absolute-git-dir'])).trimEnd();
  for(const marker of ['MERGE_HEAD','REBASE_HEAD','CHERRY_PICK_HEAD','REVERT_HEAD','rebase-merge','rebase-apply','sequencer']) {
    if(await lstat(join(gitDir,marker)).catch(()=>null)) {data.inProgress=true;break;}
  }
  return data;
}

async function overview(cwd,state) {
  const [refs,remotes,stashes,work,index]=await Promise.all([
    git(cwd,['for-each-ref','--count=300','--sort=-committerdate','--format=%(refname)%00%(objectname:short)%00%(upstream:short)%00%(upstream:track)%00%(subject)','refs/heads','refs/remotes','refs/tags']),
    git(cwd,['remote']),git(cwd,['stash','list','-n','40','--format=%gd %s']),
    git(cwd,['diff','--numstat','-z',...patchOptions]),
    git(cwd,['diff','--cached','--numstat','-z',...patchOptions])
  ]);
  return {...state,workStats:stats(work),indexStats:stats(index),
    refs:refs.split('\n').filter(Boolean).map(row=>{
      const [ref,id,tracking,track,subject]=row.split('\0');
      const [,kind,...parts]=ref.split('/');
      return {kind,name:parts.join('/'),id,tracking,track,subject:subject.slice(0,200)};
    }),remotes:remotes.split('\n').filter(Boolean),stashes:stashes.split('\n').filter(Boolean).map(s=>s.slice(0,200))};
}

async function history(cwd,state,skip) {
  if(!Number.isSafeInteger(skip) || skip<0 || skip>100000) throw Error('Página no válida');
  if(!state.head) return {commits:[],more:false,skip:0};
  const log=await git(cwd,['log','--no-show-signature','-z','--skip='+skip,'-n',String(pageSize+1),
    '--format=%H%x00%an%x00%at%x00%D%x00%s',state.head,'--']);
  const rows=log.split('\0');
  const commits=[];
  for(let i=0;i+4<rows.length;i+=5) {
    commits.push({id:rows[i],author:rows[i+1].slice(0,120),at:Number(rows[i+2])*1000,
      refs:rows[i+3].slice(0,250),title:rows[i+4].slice(0,400)});
  }
  return {commits:commits.slice(0,pageSize),more:commits.length>pageSize,skip};
}

function patchData(patch) {
  return {patch:patch.slice(0,maxPatch),shortened:patch.length>maxPatch,revision:digest(patch)};
}
async function filePatch(cwd,state,req) {
  const file=state.files.find(f=>f.path===req.file);
  const staged=req.area==='index';
  if(!file || !['work','index'].includes(req.area) || !file[req.area]) throw Error(stale);
  if(sensitive(file.path) || (file.old && sensitive(file.old))) throw Error('Revisa los archivos de credenciales en la terminal.');
  const paths=file.old && staged?[file.old,file.path]:[file.path];
  const untracked=!staged && file.work==='?';
  let patch;
  if(untracked) {
    const st=await lstat(join(cwd,file.path));
    if(!st.isFile() && !st.isSymbolicLink()) throw Error('Revisa esta carpeta o archivo especial en la terminal.');
    if(st.size>8*1024*1024) throw Error('Archivo de más de 8 MB. Revísalo en la terminal.');
    patch=await git(cwd,['diff','--no-index',...patchOptions,'--','/dev/null',file.path],{noIndex:true,preview:true});
  } else {
    patch=await git(cwd,['diff',...patchOptions,...(staged?['--cached']:[]),'--',...paths],{preview:true});
  }
  const result=patchData(patch);
  return {...result,file,area:req.area,canStage:!file.conflict && !file.submodule && !state.inProgress &&
    !result.shortened && !!patch && !patch.includes('Binary files ') && !patch.includes('\ufffd')};
}

export async function inspectGit(project,req,allowed=()=>true) {
  const repos=await repositories(project);
  const options=[...repos.keys()];
  const repo=req.op==='status' && typeof req.forFile==='string'
    ? options.find(name=>name==='.' || req.forFile.startsWith(name+'/'))
    : req.repo || options[0];
  if(!repo && req.op==='status') return {repos:[]};
  const cwd=repos.get(repo);
  if(!cwd || await realpath(cwd)!==cwd) throw Error('Repositorio no disponible en este proyecto.');
  const result={repos:options,repo,name:basename(cwd)};
  const change=['stage','unstage','commit'].includes(req.op);
  if(change) {
    if(writing.has(cwd)) throw Error('Hay otra operación de Git en curso.');
    writing.add(cwd);
  }
  try {
    let state=await current(cwd);
    if(req.op==='history') return {...result,...await history(cwd,state,req.skip??0)};
    if(req.op==='show') {
      const page=await history(cwd,state,req.skip??0);
      if(!page.commits.some(c=>c.id===req.id)) throw Error(stale);
      const patch=await git(cwd,['show','--format=fuller','--stat','--patch',...patchOptions,req.id,'--'],{preview:true});
      return {...result,...patchData(patch),id:req.id};
    }
    if(req.op==='diff') return {...result,...await filePatch(cwd,state,req),version:state.version};
    if(change) {
      if(req.confirm!==true || state.version!==req.version) throw Error(stale);
      if(state.inProgress || state.conflicts) throw Error('Resuelve primero la operación en curso en la terminal.');
      if(req.op==='commit') {
        if(state.truncated || !state.files.some(f=>f.index)) throw Error('Comprueba los archivos preparados.');
        if(typeof req.message!=='string' || !req.message.trim() || req.message.length>4000 || req.message.includes('\0'))
          throw Error('Escribe un mensaje de commit válido.');
        if(!allowed()) throw Error('Espera al final del turno de Pi.');
        await git(cwd,['commit','-m',req.message.trim()]);
        result.done='Commit guardado en el servidor';
      } else {
        const view=await filePatch(cwd,state,req);
        if(!view.canStage || view.revision!==req.revision || (req.op==='stage')!==(req.area==='work')) throw Error(stale);
        const paths=view.file.old && req.area==='index'?[view.file.old,req.file]:[req.file];
        if(!allowed()) throw Error('Espera al final del turno de Pi.');
        if(req.op==='stage') await git(cwd,['add','--',req.file]);
        else if(state.head) await git(cwd,['restore','--staged','--',...paths]);
        else await git(cwd,['rm','--cached','-f','--',...paths]);
        result.done=req.op==='stage'?'Archivo preparado':'Archivo retirado del índice';
      }
      state=await current(cwd);
    } else if(req.op!=='status') throw Error('Operación de Git no disponible.');
    return {...result,...await overview(cwd,state)};
  } finally {if(change) writing.delete(cwd);}
}
