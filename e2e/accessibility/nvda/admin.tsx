import React from 'react';
import {createRoot} from 'react-dom/client';
import {QueryClient,QueryClientProvider} from '@tanstack/react-query';
import {NextIntlClientProvider} from 'next-intl';
import {SearchParamsContext} from 'next/dist/shared/lib/hooks-client-context.shared-runtime';
import {UiStringsProvider} from '@thi360/ui';
import {APP_TIME_ZONE,INTL_FORMATS} from '@thi360/web-kit/preferences';
import {SessionProvider} from '@/features/session/session-provider';
import {Detail} from '@/features/support/detail';
import {TicketReturn} from '@/features/support/ticket-return';
import {Search} from '@/features/audit/search';
import {Board} from '@/features/reports/board';
import vi from '@/messages/vi.json';

const [,area,id]=location.pathname.split('/');
const screen=area==='support'?<Detail id={id}/>:area==='orders'?<TicketReturn kind="ORDER" sourceKey={id}/>:area==='audit'?<Search search={location.search}/>:<Board/>;
createRoot(document.querySelector('main')!).render(<NextIntlClientProvider locale="vi" timeZone={APP_TIME_ZONE} formats={INTL_FORMATS} messages={vi}><UiStringsProvider locale="vi"><QueryClientProvider client={new QueryClient({defaultOptions:{queries:{retry:false}}})}><SessionProvider><SearchParamsContext.Provider value={new URLSearchParams(location.search)}>{screen}</SearchParamsContext.Provider></SessionProvider></QueryClientProvider></UiStringsProvider></NextIntlClientProvider>);
