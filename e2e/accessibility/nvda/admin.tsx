import React,{useMemo,useSyncExternalStore} from 'react';
import {createRoot} from 'react-dom/client';
import {QueryClient,QueryClientProvider} from '@tanstack/react-query';
import {NextIntlClientProvider} from 'next-intl';
import {AppRouterContext,type AppRouterInstance} from 'next/dist/shared/lib/app-router-context.shared-runtime';
import {SearchParamsContext} from 'next/dist/shared/lib/hooks-client-context.shared-runtime';
import {UiStringsProvider} from '@thi360/ui';
import {APP_TIME_ZONE,INTL_FORMATS} from '@thi360/web-kit/preferences';
import {SessionProvider} from '@/features/session/session-provider';
import {Detail} from '@/features/support/detail';
import {TicketReturn} from '@/features/support/ticket-return';
import {Search} from '@/features/audit/search';
import {Board} from '@/features/reports/board';
import vi from '@/messages/vi.json';

const sub=(cb:()=>void)=>{addEventListener('popstate',cb);return ()=>removeEventListener('popstate',cb);};
const queryClient=new QueryClient({defaultOptions:{queries:{retry:false}}});

function App(){
  const href=useSyncExternalStore(sub,()=>location.pathname+location.search);
  const url=useMemo(()=>new URL(href,location.origin),[href]);
  const router=useMemo<AppRouterInstance>(()=>({
    push(next){history.pushState(null,'',next);dispatchEvent(new Event('popstate'));},
    replace(next){history.replaceState(null,'',next);dispatchEvent(new Event('popstate'));},
    back(){history.back();},
    forward(){history.forward();},
    refresh(){dispatchEvent(new Event('popstate'));},
    prefetch(){},
  }),[]);
  const [,area,id]=url.pathname.split('/');
  const screen=area==='support'?<Detail id={id}/>:area==='orders'?<TicketReturn kind="ORDER" sourceKey={id}/>:area==='audit'?<Search search={url.search}/>:<Board/>;
  return <NextIntlClientProvider locale="vi" timeZone={APP_TIME_ZONE} formats={INTL_FORMATS} messages={vi}><UiStringsProvider locale="vi"><QueryClientProvider client={queryClient}><AppRouterContext.Provider value={router}><SessionProvider><SearchParamsContext.Provider value={url.searchParams}>{screen}</SearchParamsContext.Provider></SessionProvider></AppRouterContext.Provider></QueryClientProvider></UiStringsProvider></NextIntlClientProvider>;
}

createRoot(document.querySelector('main')!).render(<App/>);
