// Temporary APK distribution. Serve this one signed file, never the project or credentials.
import { createServer } from 'node:http';
import { networkInterfaces } from 'node:os';
import { readFileSync } from 'node:fs';
const [host, path] = process.argv.slice(2);
if (!networkInterfaces().tailscale0?.some(a=>a.address===host)) throw Error('Se requiere Tailscale');
const apk = readFileSync(path);
const server = createServer((req,res)=>{
  if (req.url!=='/Pi-Mobile.apk' || !['HEAD','GET'].includes(req.method) ||
      req.headers.host !== host + ':8788' || !/^100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\./.test(req.socket.remoteAddress)) {
    res.writeHead(404);
    return res.end();
  }
  res.writeHead(200,{
    'Content-Type':'application/vnd.android.package-archive',
    'Content-Disposition':'attachment; filename="Pi-Mobile.apk"',
    'Content-Length':apk.length,
    'Cache-Control':'no-store',
    'X-Content-Type-Options':'nosniff'
  });
  res.end(apk);
});
server.listen(8788,host);
setTimeout(()=>server.close(),86400000).unref();
