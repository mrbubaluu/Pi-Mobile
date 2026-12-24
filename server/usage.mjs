// Account requests are read-only and use fixed origins, never a URL from the phone.
const origins = new Map([
  ['openrouter','https://openrouter.ai'],
  ['deepseek','https://api.deepseek.com'],
  ['openai-codex','https://chatgpt.com']
]);
const numeric=v=>typeof v==='number' && Number.isFinite(v);
function amount(v) {
  if(typeof v==='string' && /^-?\d+(\.\d+)?$/.test(v)) v=Number(v);
  return numeric(v)?v:undefined;
}

export function localUsage(entries,provider) {
  const totals={tokens:0,cost:0,responses:0};
  for(const entry of entries) {
    const m=entry.type==='usage'?entry:entry.type==='message'?entry.message:null;
    if(m?.provider!==provider || !m?.usage || (m.role && m.role!=='assistant')) continue;
    const u=m.usage;
    totals.tokens+=u.totalTokens??((u.input||0)+(u.output||0)+(u.cacheRead||0)+(u.cacheWrite||0));
    totals.cost+=u.cost?.total||0;
    if(m.role==='assistant') totals.responses++;
  }
  return totals;
}

export async function accountUsage(provider,baseUrl,resolveAuth,get=fetch) {
  const origin=origins.get(provider);
  const unavailable={note:'Este proveedor no ofrece una consulta de saldo compatible.'};
  if(!origin) return unavailable;
  try {
    if(new URL(baseUrl).origin!==origin) return {note:'Consulta desactivada para una dirección personalizada.'};
    const auth=await resolveAuth();
    if(!auth?.apiKey || (auth.baseUrl && new URL(auth.baseUrl).origin!==origin)) return unavailable;
    const headers={Authorization:'Bearer '+auth.apiKey,Accept:'application/json'};
    if(provider==='openai-codex' && auth.accountId) headers['ChatGPT-Account-Id']=auth.accountId;
    const read=async path=>{
      const response=await get(origin+path,{headers,signal:AbortSignal.timeout(8000),redirect:'error'});
      if(!response.ok) return null;
      return response.json();
    };
    if(provider==='openrouter') {
      const [key,credits]=await Promise.all(['/api/v1/key','/api/v1/credits'].map(path=>read(path).catch(()=>null)));
      const k=key?.data,c=credits?.data;
      const balance=numeric(c?.total_credits)&&numeric(c?.total_usage)?c.total_credits-c.total_usage:undefined;
      if(k || numeric(balance)) return {
        balance,unit:'USD',keyRemaining:amount(k?.limit_remaining),keyLimit:amount(k?.limit),
        daily:amount(k?.usage_daily),weekly:amount(k?.usage_weekly),monthly:amount(k?.usage_monthly),
        spent:amount(k?.usage),
        note:balance===undefined?'La clave no permite consultar el saldo global. Los importes corresponden a esta clave.':undefined
      };
    }
    if(provider==='deepseek') {
      const result=await read('/user/balance');
      const info=result?.balance_infos?.find(b=>['USD','CNY'].includes(b.currency) && numeric(amount(b.total_balance)));
      if(info) return {unit:info.currency,balance:amount(info.total_balance)};
    }
    if(provider==='openai-codex') {
      const result=await read('/backend-api/wham/usage');
      const windows=[result?.rate_limit?.primary_window,result?.rate_limit?.secondary_window]
        .filter(w=>numeric(w?.used_percent)).map(w=>({
          used:w.used_percent,seconds:amount(w.limit_window_seconds),resets:amount(w.reset_at)
        }));
      const balance=amount(result?.credits?.balance);
      if(windows.length || numeric(balance)) return {windows,balance,unit:'créditos'};
    }
    return {note:'El proveedor no ha autorizado la consulta o no ha enviado datos de cuota.'};
  } catch {
    return {note:'No se pudo consultar la cuenta. Comprueba la conexión y el acceso al proveedor.'};
  }
}
