"use client";
import { useEffect, useSyncExternalStore } from "react";
import { cleanFilter, ticketContext } from "../support/filters";

function allowedReturn(path: string) {
  if (/^\/(?:attempts|orders|users|questions)\/[\w-]+(?:\/versions)?$/.test(path)) return true;
  const [route, search, ...rest] = path.split("?");
  if (route && /^\/(?:orders|attempts)\/[\w-]+$/.test(route) && search && !rest.length) {
    return ticketContext(new URLSearchParams(search)) === "?" + search;
  }
  if (!route || !/^\/support\/[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(route) || rest.length) {
    return false;
  }
  return !search || cleanFilter(new URLSearchParams(search)).toString() === search;
}

const sourceKey = "journal-return";

type PendingReturnSource = { path: string; scope: string | null };
let pendingSource: PendingReturnSource | null = null;

export function rememberReturnSource(path: string, scope?: string) {
  if (!allowedReturn(path)) return;
  pendingSource = { path, scope: scope ?? null };
}

export function rememberReturnSourceOnClick(
  event: {
    button: number;
    ctrlKey: boolean;
    metaKey: boolean;
    shiftKey: boolean;
    altKey: boolean;
    defaultPrevented?: boolean;
  },
  path: string,
  scope?: string,
) {
  if (
    !event.defaultPrevented &&
    event.button === 0 &&
    !event.ctrlKey &&
    !event.metaKey &&
    !event.shiftKey &&
    !event.altKey
  ) {
    rememberReturnSource(path, scope);
  }
}

export function clearReturnSource() {
  pendingSource = null;
}

function matchesPendingSource(path: string | null, scope: string) {
  return (
    pendingSource !== null &&
    path !== null &&
    pendingSource.path === path &&
    (pendingSource.scope === null || pendingSource.scope === scope)
  );
}

function subscribe(callback: () => void) {
  window.addEventListener("popstate", callback);
  return () => window.removeEventListener("popstate", callback);
}

// A return parameter alone never establishes that the user visited the source.
export function useReturnPath(path: string | null, scope: string) {
  const marker = JSON.stringify({ scope, path });
  const verified = useSyncExternalStore(
    subscribe,
    () => {
      if (!path || !allowedReturn(path)) return null;
      const entry = history.state?.journalSource;
      if (entry != null) return entry === marker ? path : null;
      if (matchesPendingSource(path, scope)) return path;
      const ref = document.referrer ? new URL(document.referrer) : null;
      if (ref?.href === location.origin + path) return path;
      if (ref?.origin !== location.origin || sessionStorage.getItem(sourceKey) !== marker) return null;
      if (ref.pathname === "/audit" && ref.searchParams.get("returnTo") === path) return path;
      return null;
    },
    () => null,
  );

  useEffect(() => {
    if (verified) {
      const needsStamp = history.state?.journalSource !== marker;
      if (needsStamp) {
        history.replaceState({ ...history.state, journalSource: marker }, "");
      }
      if (sessionStorage.getItem(sourceKey) !== marker) {
        sessionStorage.setItem(sourceKey, marker);
      }
      if (needsStamp && pendingSource) {
        pendingSource = null;
      }
    } else if (pendingSource) {
      pendingSource = null;
    }
  });
  return verified;
}
