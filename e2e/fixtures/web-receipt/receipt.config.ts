import {defineConfig} from '@playwright/test';
const out=process.env.RECEIPT_OUT;
if(!out)throw Error('Run this config through run.mjs, which sets RECEIPT_OUT');
export default defineConfig({
  testDir:'../../tests/operations',testMatch:'web-native-receipt.spec.ts',workers:1,retries:0,
  outputDir:out+'/artifacts',reporter:[['json',{outputFile:out+'/browser.json'}]],
  use:{browserName:'chromium',trace:'off',screenshot:'off',video:'off'},
});
