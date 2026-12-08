"use client";
import { useEffect, useSyncExternalStore } from "react";
import { cleanFilter, ticketContext } from "../support/filters";

function allowedReturn(path:string){
  if(/^\/(?:attempts|orders|users|questions)\/[\w-]+(?:\/versions)?$/.test(path))return true;
  const [route,search,...rest]=path.split("?");
  if(route && /^\/(?:orders|attempts)\/[\w-]+$/.test(route) && search && !rest.length)
    return ticketContext(new URLSearchParams(search)) === "?"+search;
  if(!route||!/^\/support\/[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(route)||rest.length)return false;
  return !search||cleanFilter(new URLSearchParams(search)).toString()===search;
}

const sourceKey = "journal-return";
const listKey = "journal-verified-list";
const handoffKey = "journal-list-handoff";

function subscribe(callback: () => void) {
  window.addEventListener("popstate", callback);
  return () => window.removeEventListener("popstate", callback);
}

// Back replaces the event document with a fresh list. Carry the verified entry
// across that one navigation, bound to its viewer, filters and exact event row.
export function rememberEventReturn(list: URL, target: URL) {
  const event = /^\/audit\/events\/([\w-]+)$/.exec(location.pathname);
  const marker = sessionStorage.getItem(sourceKey);
  if (!event || !marker || list.origin !== location.origin || list.pathname !== "/audit" ||
      target.origin !== list.origin || target.pathname !== list.pathname ||
      target.search !== list.search || target.hash !== "#event-" + event[1] ||
      sessionStorage.getItem(listKey) !== JSON.stringify([marker, list.pathname + list.search])) return;
  sessionStorage.setItem(handoffKey, JSON.stringify([marker, location.origin + location.pathname + location.search, target.href]));
}

// A return parameter alone never establishes that the user visited the source.
export function useReturnPath(path: string | null, scope: string) {
  const marker = JSON.stringify({ scope, path });
  const verified = useSyncExternalStore(subscribe, () => {
    if (!path || !allowedReturn(path)) return null;
    const entry = history.state?.journalSource;
    if (entry != null) return entry === marker ? path : null;
    const ref = document.referrer ? new URL(document.referrer) : null;
    if (ref?.href === location.origin + path) return path;
    if (ref?.origin !== location.origin || sessionStorage.getItem(sourceKey) !== marker) return null;
    if (ref.pathname === "/audit" && ref.searchParams.get("returnTo") === path) return path;
    return sessionStorage.getItem(handoffKey) === JSON.stringify([marker, ref.href, location.href]) ? path : null;
  }, () => null);

  useEffect(() => {
    if (verified) {
      history.replaceState({ ...history.state, journalSource: marker }, "");
      sessionStorage.setItem(sourceKey, marker);
      sessionStorage.setItem(listKey, JSON.stringify([marker, location.pathname + location.search]));
      sessionStorage.removeItem(handoffKey);
    }
  }, [verified, marker]);
  return verified;
}
