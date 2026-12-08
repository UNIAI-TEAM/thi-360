'use strict';
// Server-side only, in the disposable Next process. Never used by a browser or product build.
const {THI360_API_URL:origin,RECEIPT_LINK:link,RECEIPT_OWNERS} = process.env;
if (!/^http:\/\/127\.0\.0\.1:\d+$/.test(origin) || !link || link.length!==72) throw Error('Invalid local receipt fixture');
const owners=JSON.parse(RECEIPT_OWNERS);
if (owners.length!==2 || !owners.every(n=>/^intake\.[0-9a-f-]+$/.test(n))) throw Error('Invalid receipt fixture learners');
const send=globalThis.fetch.bind(globalThis);
globalThis.fetch=async(input,init)=>{
  const url=new URL(input instanceof Request?input.url:input);
  if(url.origin!==origin || !(url.pathname==='/api/v1/auth/login'||url.pathname.startsWith('/api/v1/me/support/')))return send(input,init);
  const req=new Request(input,init),headers=new Headers(req.headers);
  for(const n of ['X-Receipt-Fixture-Link','X-Receipt-Fixture-Subject','Thi360-Client-Proof'])headers.delete(n);
  if(!headers.has('authorization')){
    if(url.pathname==='/api/v1/auth/login' && req.method==='POST'){
      const input=req.body?.getReader();if(!input)return send(new Request(req,{headers,redirect:'manual'}));
      const parts=[];let size=0;
      for(;;){const {done,value}=await input.read();if(done)break;if((size+=value.length)>8192){await input.cancel();return new Response(null,{status:413});}parts.push(value);}
      const body=Buffer.concat(parts);let id;try{id=JSON.parse(body).identifier;}catch{}
      if(owners.includes(id)){headers.set('X-Receipt-Fixture-Link',link);headers.set('X-Receipt-Fixture-Subject',id);}
      return send(url,{method:req.method,headers,body,signal:req.signal,redirect:'manual'});
    }
    headers.set('X-Receipt-Fixture-Link',link);
  }
  return send(new Request(req,{headers,redirect:'manual'}));
};
