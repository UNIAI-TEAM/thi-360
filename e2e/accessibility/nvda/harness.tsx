import React from 'react';
import {createRoot} from 'react-dom/client';
import {NextIntlClientProvider} from 'next-intl';
import {UiStringsProvider} from '@thi360/ui';
import {QueryClient,QueryClientProvider} from '@tanstack/react-query';
import {SupportList} from '@/features/support/list';
import vi from '@/messages/vi.json';
import {APP_TIME_ZONE,INTL_FORMATS,resolveIntlLocale} from '@thi360/web-kit/preferences';

window.fixtureReads=[];
const api={listMySupportTickets:async({state})=>{
    window.fixtureReads.push(state||'all');
    return {items:[],nextCursor:null};
}};
createRoot(document.querySelector('main')).render(
  <NextIntlClientProvider locale={resolveIntlLocale('vi')} messages={vi} formats={INTL_FORMATS} timeZone={APP_TIME_ZONE}>
    <UiStringsProvider locale="vi"><QueryClientProvider client={new QueryClient({defaultOptions:{queries:{retry:false}}})}>
      <SupportList owner="test" api={api} intake={false}/>
    </QueryClientProvider></UiStringsProvider>
  </NextIntlClientProvider>
);
