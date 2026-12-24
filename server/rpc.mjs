import { spawn } from 'node:child_process';
import { EventEmitter } from 'node:events';

// Pi frames only on LF. Unicode U+2028 and U+2029 can appear inside JSON strings.
export class Rpc extends EventEmitter {
  pending = new Map();
  seq = 0;
  constructor(program, cwd, session, args = [], agentDir) {
    super();
    const child = this.child = spawn(program, [
      '--mode', 'rpc', '--offline', ...args, '--session-id', session
    ], { cwd, env:agentDir?{...process.env,PI_CODING_AGENT_DIR:agentDir}:process.env, stdio: ['pipe', 'pipe', 'pipe'] });
    let buffer = '', stderr = '';
    child.stdout.setEncoding('utf8');
    child.stdout.on('data', chunk => {
      buffer += chunk;
      let end;
      while ((end = buffer.indexOf('\n')) !== -1) {
        const line = buffer.slice(0, end);
        buffer = buffer.slice(end + 1);
        if (!line.trim()) continue;
        let msg;
        try { msg = JSON.parse(line); } catch { continue; }
        if (typeof msg?.type !== 'string') continue;
        if (msg.type !== 'response') this.emit('event', msg);
        else {
          const callback = this.pending.get(msg.id);
          this.pending.delete(msg.id);
          callback?.(msg);
        }
      }
    });
    child.stderr.setEncoding('utf8');
    child.stderr.on('data', data => { stderr = (stderr + data).slice(-600); });
    child.stdin.on('error', () => this.close());
    child.on('error', err => { stderr = err.message; });
    child.once('close', () => {
      this.closed = true;
      const error = 'Se ha cerrado Pi. ' + stderr;
      for (const callback of this.pending.values()) callback({error});
      this.pending.clear();
      this.emit('closed', error);
    });
  }
  write(msg) {
    if (this.closed || !this.child.stdin.writable) throw Error('Pi no está disponible');
    this.child.stdin.write(JSON.stringify(msg) + '\n');
  }
  call(type, fields = {}) {
    return new Promise((resolve, reject) => {
      const id = String(++this.seq);
      this.write({ ...fields, type, id });
      this.pending.set(id, result => result.success ? resolve(result.data) : reject(Error(result.error)));
    });
  }
  close() {
    if (!this.closed) {
      this.child.kill();
      setTimeout(() => { if (!this.closed) this.child.kill('SIGKILL'); }, 3000).unref();
    }
  }
}
