import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

// Browser and NVDA are owned by the calibrated job; no system keyboard or network service here.
export async function adminCases({browser,repo,eb,smoke,result,spoken,settled,hash}) {
 const dir=path.dirname(fileURLToPath(import.meta.url)),app=path.join(repo,'apps/web-admin');
 const built=await eb.build({absWorkingDir:app,tsconfig:path.join(app,'tsconfig.json'),stdin:{loader:'tsx',resolveDir:app,contents:fs.readFileSync(path.join(dir,'admin.tsx'),'utf8')},alias:{'@':path.join(app,'src')},platform:'browser',bundle:true,minify:true,jsx:'automatic',loader:{'.css':'empty'},define:{'process.env.NODE_ENV':'"production"','process.env.__NEXT_ROUTER_BASEPATH':'""','process.env.__NEXT_TRAILING_SLASH':'false','process.env.__NEXT_I18N_SUPPORT':'false','process.env.__NEXT_CROSS_ORIGIN':'""'},banner:{js:'var process={env:{NODE_ENV:"production"},browser:true};'},write:false,metafile:true});
 const sources=Object.keys(built.metafile.inputs).map(n=>path.resolve(app,n));
 for(const n of ['support/detail','support/ticket-return','audit/search','reports/board','reports/export-dialog'])assert(sources.includes(path.join(app,'src/features',n+'.tsx')));
 result.adminBundleSha256=hash(built.outputFiles[0].contents);
 const page=await browser.newPage({viewport:{width:900,height:800}}),origin='http://admin.invalid',ticket='6188c126-d962-4ce0-a492-abc000000100',order='DH20261208';
 const session={id:'reader-fixture',realm:'APP',permissions:['SUPPORT.VIEW','ORDER.VIEW','AUDIT.VIEW','REPORT.VIEW','REPORT.EXPORT']};
 const dictionary=[{key:'paidOrders',group:'COMMERCE',family:'PURCHASE',unit:'COUNT',dateField:'paidAt',ruleVersion:'reader-v1'}];
 const bad=[], reads=[];
 await page.route('**/*',async r=>{
  const u=new URL(r.request().url()),p=u.pathname;
  if(u.origin!==origin || r.request().method()!=='GET'){bad.push(p);return r.abort();}
  if(p==='/fixture.js')return r.fulfill({contentType:'text/javascript',body:Buffer.from(built.outputFiles[0].contents)});
  if(/^\/(support|orders|reports|audit)(\/|$)/.test(p))return r.fulfill({contentType:'text/html; charset=utf-8',body:'<html lang="vi"><meta charset="utf-8"><title>Vận hành</title><main></main><script src="/fixture.js"></script></html>'});
  const data={
   '/api/v1/me':session, '/api/v1/admin/operations/entries':{desk:true,reports:true},
   ['/api/v1/admin/support/tickets/'+ticket]:{ticket:{ticketId:ticket,category:'ORDER',state:'NEW'},version:1,ownerId:'operator',queueId:'desk',destination:{kind:'ORDER',key:order}},
   ['/api/v1/admin/support/tickets/'+ticket+'/messages']:{items:[],nextCursor:null},
   '/api/v1/admin/audit-events':{items:[],page:0,size:25,totalItems:0},
   '/api/v1/admin/reports/dictionary':dictionary,
   '/api/v1/admin/reports/snapshots/speech-cut':{snapshotId:'speech-cut',asOf:'2026-12-07T08:10:00Z',definitionVersion:'reader-v1',filter:{group:'COMMERCE',fromDate:'2026-12-01',toDate:'2026-12-07',zone:'Asia/Ho_Chi_Minh'},dictionary,totals:{paidOrders:{value:17,availability:'DATA'}}}
  };
  if(!Object.hasOwn(data,p)){bad.push(p);return r.abort();}
  reads.push(u);return r.fulfill({json:data[p]});
 });
 // Each speech observation starts once earlier speech has settled, immediately before the real keyboard action.
 async function focus(key,target,label,negative,kind,role){
   const offset=await settled();await page.keyboard.press(key);await target.waitFor({timeout:10000});
   await page.waitForFunction(e=>document.hasFocus()&&document.activeElement===e,await target.elementHandle(),{timeout:5000});
   await spoken(offset,label,negative,role);
   result.tests.push({case:kind,key,expectedLabel:label,focusMatched:true,labelSpoken:smoke?null:true,...(role?{expectedRole:role,roleSpoken:smoke?null:true}:{})});
 }
 const button=t=>page.getByRole('button',{name:t,exact:true}),link=t=>page.getByRole('link',{name:t,exact:true});
 try {
   await page.bringToFront();result.phase='deskReturn';
   await page.goto(origin+'/support/'+ticket+'?state=NEW');
   const back=link('Về hàng chờ'),copyCode=button('Sao chép Mã phiếu').last(),out=link('Mở đơn hàng liên quan'),ticketLink=link('Hồ sơ hỗ trợ');
   await back.waitFor();await copyCode.focus();await focus('Tab',out,'Mở đơn hàng liên quan','Hồ sơ hỗ trợ','VH-04: order destination');
   await page.keyboard.press('Enter');await ticketLink.waitFor();assert.equal(new URL(page.url()).pathname,'/orders/'+order);
   await focus('Tab',ticketLink,'Hồ sơ hỗ trợ','Mở đơn hàng liên quan','VH-04: link back to originating ticket');
   await page.keyboard.press('Enter');await back.waitFor();assert.equal(page.url(),origin+'/support/'+ticket+'?state=NEW');
   result.phase='journalFilter';await page.goto(origin+'/audit');
   const code=page.getByRole('searchbox',{name:'Mã đối tượng'}).or(page.getByRole('textbox',{name:'Mã đối tượng'}));
   await code.focus();const action=page.getByRole('textbox',{name:'Hành động',exact:true});
   await focus('Tab',action,'Hành động','Mã người thực hiện','NK-01: action filter');
   const filtered=page.waitForResponse(r=>{const u=new URL(r.url());return u.pathname==='/api/v1/admin/audit-events'&&u.searchParams.get('action')==='READER_CHECK';});
   await action.fill('READER_CHECK');await page.keyboard.press('Enter');await page.waitForURL(u=>u.searchParams.get('action')==='READER_CHECK');
   await filtered;await page.getByText('Không có bản ghi phù hợp',{exact:true}).waitFor();assert(reads.some(u=>u.pathname==='/api/v1/admin/audit-events'&&u.searchParams.get('action')==='READER_CHECK'));
   result.phase='reportPreview';await page.goto(origin+'/reports?snapshot=speech-cut&mode=totals');
   await page.locator('#report-result table').waitFor();
   const apply=button('Xem báo cáo'),level=page.getByRole('combobox',{name:/Kiểu báo cáo/});
   await level.focus();await focus('Tab',apply,'Xem báo cáo','Xuất CSV','BC-01: apply at new cut');
   const trigger=button('Xuất CSV'),create=button('Tạo tệp CSV');
   await trigger.focus();await focus('Enter',create,'Tạo tệp CSV',null,'BC-03: open preview');
   assert(await page.getByRole('dialog').isVisible());
   await focus('Escape',trigger,'Xuất CSV',null,'BC-03: close preview restores focus','button');
   assert.equal(await page.getByRole('dialog').count(),0);assert.deepEqual(bad,[]);assert(reads.length>0);
 } finally {await page.close();}
}
