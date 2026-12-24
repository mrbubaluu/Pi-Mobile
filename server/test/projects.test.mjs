import {test} from 'node:test';
import {strict as assert} from 'node:assert';
import {join} from 'node:path';
import {tmpdir} from 'node:os';
import {mkdirSync,mkdtempSync,writeFileSync,readFileSync,rmSync,renameSync,symlinkSync,statSync} from 'node:fs';
import {projectDirectory} from '../projects.mjs';

function fixture(t) {
  const root=mkdtempSync(join(tmpdir(),'pi-projects-'));
  t.after(()=>rmSync(root,{recursive:true,force:true}));
  const file=join(root,'config.json');
  const config={projects:{},agentDir:'/example',port:8787};
  writeFileSync(file,JSON.stringify(config));
  config.index=new Map();
  const browse=(path=root)=>projectDirectory(config,file,{op:'browse',path});
  const apply=(dir,name,op='mkdir',allowed)=>projectDirectory(config,file,{op,path:dir.path,name,stamp:dir.stamp},undefined,allowed);
  return {root,file,config,browse,apply};
}
test('Directorio nuevo, anidación, alias y configuración persistente sin duplicados',async t=>{
  const {root,file,config,browse,apply}=fixture(t);
  const start=await browse();
  assert.deepEqual(start.folders,[]);
  const folder=await apply(start,'Pruebas del móvil');
  assert.equal(folder.path,join(root,'Pruebas del móvil'));
  const child=await apply(folder,'Web');
  assert.equal(child.parent,folder.path);
  assert.deepEqual((await browse(folder.path)).folders,['Web']);
  assert.deepEqual(config.projects,{});
  await assert.rejects(apply(folder,'Web'),/Ya existe/);
  const name='Página principal';
  assert.deepEqual(await apply(child,name,'register'),{project:name,created:true});
  assert.equal((await browse(child.path)).project,name);
  assert.deepEqual(await apply(child,'Otro nombre','register'),{project:name,created:false});
  await assert.rejects(apply(folder,name,'register'),/otro/);
  await apply(folder,'Carpeta base','register');
  assert.deepEqual(JSON.parse(readFileSync(file)),{port:8787,agentDir:'/example',projects:{
    [name]:child.path,'Carpeta base':folder.path
  }});
  assert.equal(statSync(file).mode&0o777,0o600);
});
test('El selector rechaza enlaces, rutas obsoletas, nombres inválidos y credenciales',async t=>{
  const {root,config,browse,apply}=fixture(t);
  mkdirSync(join(root,'.ssh'));
  mkdirSync(join(root,'real'));
  symlinkSync(join(root,'real'),join(root,'alias'));
  assert.deepEqual((await browse()).folders,['real']);
  for(const path of ['relative',join(root,'alias'),root+'/../',join(root,'.ssh'),'/proc','/dev','/sys',join(root,'config.json')])
    await assert.rejects(browse(path));
  const folder=await browse(join(root,'real'));
  for(const name of ['','.', '..','a/b','../escape','\nabc\nx','.ssh','.env','a\0b','x'.repeat(256)])
    await assert.rejects(apply(folder,name));
  await assert.rejects(apply(folder,'__proto__','register'));
  await assert.rejects(apply(folder,'revocado','mkdir',()=>false));
  renameSync(folder.path,join(root,'moved'));
  mkdirSync(folder.path);
  await assert.rejects(apply(folder,'wrong'),/cambiado/);
  await assert.rejects(apply(folder,'wrong','register'),/cambiado/);
  assert.deepEqual(config.projects,{});
  assert.deepEqual((await browse(folder.path)).folders,[]);
});
