"use client";

import { createContext, type ReactNode, useContext, useEffect, useState } from "react";

interface BreadcrumbLeafContextValue {
  leaf: string | null;
  setLeaf: (leaf: string | null) => void;
}

const BreadcrumbLeafContext = createContext<BreadcrumbLeafContextValue | null>(null);

export function BreadcrumbLeafProvider({ children }: { children: ReactNode }) {
  const [leaf, setLeaf] = useState<string | null>(null);
  return (
    <BreadcrumbLeafContext.Provider value={{ leaf, setLeaf }}>
      {children}
    </BreadcrumbLeafContext.Provider>
  );
}

export function useBreadcrumbLeaf(): string | null {
  return useContext(BreadcrumbLeafContext)?.leaf ?? null;
}

export function useSetBreadcrumbLeaf(label: string | null | undefined): void {
  const setLeaf = useContext(BreadcrumbLeafContext)?.setLeaf;
  useEffect(() => {
    if (!setLeaf) return;
    if (!label) {
      setLeaf(null);
      return;
    }
    setLeaf(label);
    return () => setLeaf(null);
  }, [setLeaf, label]);
}
