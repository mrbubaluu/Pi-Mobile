// Field descriptions are shared with the mobile app. Never send the raw settings file.
const mode = ['one-at-a-time','all'];
const fields = [];
let group;
function option(id, label, fallback, options) {
  const kind = Array.isArray(options) ? 'choice' : typeof fallback === 'boolean' ? 'switch' :
    typeof fallback === 'number' ? 'number' : Array.isArray(fallback) ? 'list' : 'text';
  fields.push({id,group,label,kind,fallback,...(Array.isArray(options)?{options}:options)});
}
group = 'Modelo y mensajes';
option('defaultProvider','Proveedor predeterminado','');
option('defaultModel','Modelo predeterminado','');
option('defaultThinkingLevel','Razonamiento por defecto','medium',['off','minimal','low','medium','high','xhigh']);
option('hideThinkingBlock','Ocultar razonamiento',false);
option('enabledModels','Modelos para alternar',[]);
option('steeringMode','Entrega de redirecciones',mode[0],mode);
option('followUpMode','Entrega de la cola',mode[0],mode);
for (const [level, label] of Object.entries({minimal:'mínimo',low:'bajo',medium:'medio',high:'alto'})) {
  option('thinkingBudgets.'+level,'Tokens de razonamiento · '+label,0,{optional:true});
}
group = 'Contexto y ramas';
option('compaction.enabled','Compactación automática',true);
option('compaction.reserveTokens','Tokens reservados',16384);
option('compaction.keepRecentTokens','Tokens recientes',20000);
option('branchSummary.reserveTokens','Reserva para el resumen de rama',16384);
option('branchSummary.skipPrompt','Omitir pregunta de resumen',false);
option('treeFilterMode','Filtro del árbol','default',['default','no-tools','user-only','labeled-only','all']);
group = 'Red y reintentos';
option('transport','Transporte de Pi','auto',['auto','sse','websocket','websocket-cached']);
option('httpIdleTimeoutMs','Espera HTTP (ms)',300000);
option('websocketConnectTimeoutMs','Conexión WebSocket (ms)',15000);
option('httpProxy','Proxy HTTP','',{secret:true});
option('retry.enabled','Reintentos automáticos',true);
option('retry.maxRetries','Máximo de reintentos',3);
option('retry.baseDelayMs','Espera inicial (ms)',2000);
option('retry.provider.timeoutMs','Tiempo del proveedor (ms)',0,{optional:true});
option('retry.provider.maxRetries','Reintentos del proveedor',0);
option('retry.provider.maxRetryDelayMs','Espera máxima del proveedor (ms)',60000);
group = 'Aspecto de la terminal';
option('theme','Tema de Pi','dark');
option('quietStartup','Inicio silencioso',false);
option('collapseChangelog','Resumir novedades',false);
option('doubleEscapeAction','Doble pulsación de Esc','tree',['tree','fork','none']);
option('editorPaddingX','Margen del editor',0,{max:3});
option('outputPad','Margen de la respuesta',1,{max:1});
option('autocompleteMaxVisible','Sugerencias visibles',5,{min:3,max:20});
option('showHardwareCursor','Mostrar cursor físico',false);
option('terminal.clearOnShrink','Limpiar líneas sobrantes',false);
option('terminal.showTerminalProgress','Progreso de la terminal',false);
option('markdown.codeBlockIndent','Sangría del código','  ');
group = 'Imágenes';
option('terminal.showImages','Mostrar imágenes en terminal',true);
option('terminal.imageWidthCells','Anchura en celdas',60,{min:1});
option('images.autoResize','Redimensionar automáticamente',true);
option('images.blockImages','Bloquear envío de imágenes',false);
group = 'Confianza y privacidad';
option('defaultProjectTrust','Confianza en proyectos nuevos','ask',['ask','always','never']);
option('warnings.anthropicExtraUsage','Aviso de uso adicional de Anthropic',true);
option('enableInstallTelemetry','Telemetría de instalación',true);
option('enableAnalytics','Compartir analíticas',false);
group = 'Recursos y herramientas';
option('enableSkillCommands','Comandos de habilidades',true);
for (const [key,label] of Object.entries({packages:'Paquetes',extensions:'Extensiones',skills:'Habilidades',
  prompts:'Plantillas de instrucciones',themes:'Temas',npmCommand:'Comando npm y argumentos'})) option(key,label,[]);
option('externalEditor','Editor externo','');
option('shellPath','Ruta de la shell','');
option('shellCommandPrefix','Prefijo de órdenes','',{secret:true});
option('sessionDir','Directorio de sesiones','');

export function preferences(storage) {
  let settings;
  storage.withLock('global', raw=>{ settings = JSON.parse(raw || '{}'); });
  return fields.map(({fallback,optional,...meta})=>{
    const current = meta.id.split('.').reduce((obj,key)=>obj?.[key],settings);
    const value = current ?? (optional ? '' : fallback);
    return {...meta, configured:current!==undefined,
      value:meta.secret ? '' : meta.kind==='list' ? value.map(v=>typeof v==='string'?v:JSON.stringify(v)).join('\n') : value};
  });
}

function parse(field, raw) {
  if (raw === null) return undefined;
  switch (field.kind) {
    case 'switch': if (typeof raw==='boolean') return raw; break;
    case 'choice': if (field.options.includes(raw)) return raw; break;
    case 'number': {
      if (!/^\d+$/.test(String(raw))) break;
      const number = Number(raw);
      if (number >= (field.min ?? 0) && number <= (field.max ?? 2147483647)) return number;
      break;
    }
    case 'list':
      if (typeof raw==='string' && raw.length<=30000) return raw.split('\n').map(s=>s.trim()).filter(Boolean).map(s=>{
        if (field.id!=='packages' || !s.startsWith('{')) return s;
        const obj=JSON.parse(s);
        if (!obj.source || typeof obj.source!=='string') throw Error('Paquete no válido');
        return obj;
      });
      break;
    case 'text':
      if (typeof raw==='string' && raw.length<=2048 && !/[\r\n\0]/.test(raw)) {
        if (field.id==='httpProxy' && !/^https?:\/\//.test(raw)) break;
        if (field.id==='markdown.codeBlockIndent') return raw;
        if (raw.trim()) return raw.trim();
      }
      break;
  }
  throw Error('Valor no válido para '+field.label);
}

export function changePreference(storage, {key,value}) {
  const field = fields.find(f=>f.id===key);
  if(!field) throw Error('Ajuste desconocido');
  const next = parse(field,value);
  storage.withLock('global',raw=>{
    let obj = JSON.parse(raw || '{}');
    const settings = obj, keys=key.split('.'), last=keys.pop();
    for(const segment of keys) obj = obj[segment] ??= {};
    if(next===undefined) delete obj[last];
    else obj[last]=next;
    return JSON.stringify(settings,null,2)+'\n';
  });
}
