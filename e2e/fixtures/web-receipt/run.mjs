import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {once} from 'node:events';
import {readFile,writeFile,readdir} from 'node:fs/promises';
import {join,resolve} from 'node:path';
import {waitForNext} from '../../tests/helpers/next-ready.mjs';
const origin='http://localhost:39362',api=process.env.RECEIPT_API,out=process.env.RECEIPT_OUT;
assert(/^http:\/\/127\.0\.0\.1:\d+$/.test(api)&&out);
const env=Object.fromEntries(Object.entries(process.env).filter(([k])=>/^(PATH|SystemRoot|ComSpec|WINDIR|PATHEXT|HOME|USERPROFILE|TMP|TEMP|LOCALAPPDATA|APPDATA|PLAYWRIGHT_BROWSERS_PATH|CI|LANG|LC_ALL)$/i.test(k)));
const dir=resolve('e2e/fixtures/web-receipt'),owners=['HT_A_USER','HT_B_USER'].map(k=>process.env[k]);assert(owners.every(Boolean));
const web=spawn(process.execPath,['--require',join(dir,'web-peer.cjs'),'node_modules/next/dist/bin/next','start','-H','127.0.0.1','-p','39362'],{
  cwd:resolve('apps/web-student'),windowsHide:true,stdio:'ignore',env:{...env,THI360_CTX_SECRET:process.env.THI360_CTX_SECRET,THI360_WEB_URL:origin,THI360_API_URL:api,NEXT_TELEMETRY_DISABLED:'1',RECEIPT_LINK:process.env.RECEIPT_LINK,RECEIPT_OWNERS:JSON.stringify(owners)}});
try{
  await waitForNext(web,origin);
  const testEnv={...env,THI360_WEB_URL:origin,RECEIPT_OUT:out};
  for(const k of ['HT_A_USER','HT_B_USER','HT_A_PASSWORD','HT_B_PASSWORD'])testEnv[k]=process.env[k];
  const child=spawn(process.execPath,['node_modules/@playwright/test/cli.js','test','--config','fixtures/web-receipt/receipt.config.ts'],{
    cwd:resolve('e2e'),env:testEnv,stdio:'inherit',windowsHide:true});const [code]=await once(child,'exit');assert.equal(code,0);
  const rep=JSON.parse(await readFile(join(out,'browser.json'),'utf8'));assert.deepEqual(['expected','unexpected','flaky','skipped'].map(k=>rep.stats[k]),[1,0,0,0]);
  const [suite]=rep.suites;assert.equal(suite.specs.length,1);assert.equal(suite.specs[0].file,'web-native-receipt.spec.ts');
  const files=await readdir(join(out,'artifacts'),{recursive:true});const ids=files.filter(x=>x.endsWith('web-receipt.json'));assert.equal(ids.length,1);
  const receipt=JSON.parse(await readFile(join(out,'artifacts',ids[0]),'utf8'));await writeFile(join(out,'receipt.json'),JSON.stringify(receipt),{flag:'wx'});
}finally{web.kill();}
