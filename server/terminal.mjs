import pty from 'node-pty';
import headless from '@xterm/headless';
import serialize from '@xterm/addon-serialize';
import {execFile} from 'node:child_process';
import {randomUUID} from 'node:crypto';

function dimensions({cols,rows}) {
  if (!Number.isInteger(cols) || !Number.isInteger(rows) || cols<12 || cols>320 || rows<3 || rows>160)
    throw Error('Tamaño de terminal no válido');
  return {cols,rows};
}

const ansi=[0x141414,0xef7777,0x88d692,0xe5ca80,0x729ff0,0xc799db,0x73ced1,0xdddddd,
            0x777777,0xff9595,0xa7ebb0,0xf5df9e,0x9ec3ff,0xdfb4f9,0x9eeaf0,0xffffff];
function palette(n) {
  if(n<16) return ansi[n];
  if(n>=232) return (8+10*(n-232))*0x010101;
  const level=v=>v ? 55+40*v : 0;
  n-=16;
  return (level(Math.floor(n/36))<<16) | (level(Math.floor(n/6)%6)<<8) | level(n%6);
}

// Each run is [column, text, foreground, background, style bits, cell width].
// Keep wide glyphs and combining characters isolated so later columns never drift.
function runs(line,cols,cell) {
  const result=[];
  let prev;
  for(let x=0;x<cols;x++){
    line.getCell(x,cell);
    const width=cell.getWidth();
    if(!width) continue;
    const ch=cell.isInvisible()?' ':cell.getChars()||' ';
    let fg=cell.isFgDefault()?0xe7e7e7:cell.isFgPalette()?palette(cell.getFgColor()):cell.getFgColor();
    let bg=cell.isBgDefault()?0:cell.isBgPalette()?palette(cell.getBgColor()):cell.getBgColor();
    if(cell.isInverse()) [fg,bg]=[bg,fg];
    const style=(cell.isBold()?1:0)|(cell.isUnderline()?2:0)|(cell.isDim()?4:0)|
        (cell.isItalic()?8:0)|(cell.isStrikethrough()?16:0);
    if(ch===' ' && !bg && !(style&18) && !prev) continue;
    const simple=width===1 && ch.length===1;
    if(simple && prev && prev[2]===fg && prev[3]===bg && prev[4]===style) {
      prev[1]+=ch;
      prev[5]++;
    } else {
      const run=[x,ch,fg,bg,style,width];
      result.push(run);
      prev=simple?run:undefined;
    }
  }
  while(result.length) {
    const last=result.at(-1);
    if(last[3] || last[4]&18) break;
    const trim=last[1].replace(/ +$/,'');
    if(!trim) {result.pop();continue;}
    last[5]-=last[1].length-trim.length;
    last[1]=trim;
    break;
  }
  return result;
}

export class NativePi {
  constructor(config,project,id,ws,done,kind='pi') {
    this.owner=ws.device;
    this.kind=kind;
    this.offset=0;
    this.screen=new headless.Terminal({allowProposedApi:true,cols:60,rows:24,scrollback:300});
    this.serialize=new serialize.SerializeAddon();
    this.screen.loadAddon(this.serialize);
    const shell=kind==='shell';
    let program=shell?'/bin/bash':config.pi;
    let args=shell?['-i']:['--offline',...(config.args||[]),'--session-id',id];
    // Interactive Bash runs as an ordinary login user in its own PTY. Pi and
    // RPC commands remain children of the restricted bridge service.
    if(shell && process.env.PI_MOBILE_USER_SHELL==='1') {
      this.unit='pi-mobile-bash-'+randomUUID()+'.service';
      program='/usr/bin/systemd-run';
      args=['--user','--quiet','--pty','--wait','--collect','--same-dir','--unit='+this.unit,
        '--property=PartOf=pi-mobile.service','--property=TimeoutStopSec=3s','--property=UMask=0077',
        '--setenv=TERM=xterm-256color','--setenv=COLORTERM=truecolor','--setenv=PATH','/bin/bash','-i'];
    }
    this.proc=pty.spawn(program,args,{
      name:'xterm-256color',cwd:config.projects[project],cols:60,rows:24,
      env:{...process.env,TERM:'xterm-256color',COLORTERM:'truecolor',PI_CODING_AGENT_DIR:config.agentDir}
    });
    this.screen.onData(data=>{if(this.frames && !this.stopped) this.proc.write(data);});
    for(const final of ['h','l']) {
      this.screen.parser.registerCsiHandler({prefix:'?',final},params=>{
        if(params.includes(25)) this.hideCursor=final==='l';
        return false;
      });
    }
    this.proc.onData(data=>{
      this.screen.write(data,()=>{
        if(this.stopped || !this.client) return;
        if(this.frames) this.schedule();
        else this.client.deliver({type:'terminal_data',data});
      });
    });
    this.proc.onExit(({exitCode})=>{
      this.stopped=true;
      this.client=null;
      clearTimeout(this.timer);
      clearTimeout(this.force);
      clearTimeout(this.paint);
      this.screen.dispose();
      done(exitCode,!!this.force);
    });
    this.detach();
  }
  schedule() {
    this.paint ??= setTimeout(()=>this.render(),32);
  }
  render() {
    clearTimeout(this.paint);
    this.paint=null;
    if(this.stopped || !this.client || !this.frames) return;
    const {cols,rows,buffer,modes}=this.screen;
    const b=buffer.active;
    this.offset=Math.min(this.offset,b.baseY);
    const lines=[],wrapped=[];
    const cell=b.getNullCell();
    for(let i=0;i<rows;i++){
      const line=b.getLine(b.baseY-this.offset+i);
      if(i && line?.isWrapped) wrapped.push(i);
      lines.push(line?runs(line,cols,cell):[]);
    }
    this.client.deliver({type:'terminal_frame',cols,rows,lines,wrapped,offset:this.offset,history:b.baseY,
      x:Math.min(cols-1,b.cursorX),y:this.hideCursor||this.offset?-1:b.cursorY,
      applicationCursor:modes.applicationCursorKeysMode});
  }
  check(ws) {
    if(ws.device!==this.owner || this.stopped) throw Error('Otra conexión está utilizando la terminal');
  }
  attach(ws,req) {
    this.check(ws);
    const {cols,rows}=dimensions(req);
    clearTimeout(this.timer);
    this.frames=req.frames===true;
    this.offset=0;
    this.client=ws;
    if(!this.frames) ws.deliver({type:'terminal_data',reset:true,data:this.serialize.serialize({scrollback:100})});
    this.resize({cols,rows});
    this.render();
  }
  resize(req) {
    const {cols,rows}=dimensions(req);
    this.screen.resize(cols,rows);
    this.proc.resize(cols,rows);
    if(this.frames) this.schedule();
  }
  detach(ws) {
    if(ws && ws!==this.client) return;
    this.client=null;
    clearTimeout(this.timer);
    this.timer=setTimeout(()=>this.close(),30*60*1000).unref();
  }
  input(ws,req) {
    this.check(ws);
    if(req.type==='terminal_close') return this.close();
    if(req.type==='terminal_attach') return this.attach(ws,req);
    if(ws!==this.client) throw Error('Vuelve a abrir la terminal');
    if(req.type==='terminal_size') return this.resize(req);
    if(req.type==='terminal_scroll' && this.frames && Number.isInteger(req.delta)) {
      // Fullscreen Pi consumes wheel events in the alternate buffer (no scrollback).
      if(this.kind==='pi' && this.screen.buffer.active.type==='alternate' && this.screen.modes.mouseTrackingMode!=='none') {
        const wheel=req.delta>0?64:65;
        const row=Math.max(1,Math.floor(this.screen.rows/3));
        this.proc.write(('\x1b[<'+wheel+';3;'+row+'M').repeat(Math.min(12,Math.ceil(Math.abs(req.delta)/3))));
        return;
      }
      this.offset=Math.max(0,Math.min(this.offset+req.delta,this.screen.buffer.active.baseY));
      return this.schedule();
    }
    if(req.type==='terminal_write' && typeof req.data==='string' && req.data.length<=60000) {
      if(this.offset) { this.offset=0; this.schedule(); }
      this.proc.write(req.data);
      return;
    }
    throw Error('Vuelve al chat para realizar esta acción');
  }
  close() {
    if(this.stopped || this.force) return;
    if(this.unit) execFile('/usr/bin/systemctl',['--user','--no-block','stop',this.unit],{timeout:5000},()=>{});
    this.proc.kill(this.kind==='shell'?'SIGHUP':'SIGTERM');
    this.force=setTimeout(()=>{if(!this.stopped) this.proc.kill('SIGKILL');},4000).unref();
  }
}
