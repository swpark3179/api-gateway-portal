import { useEffect, useState } from "react";
import { api } from "../../lib/http";
import type { Catalog } from "../../lib/types";

let cached: Catalog | null = null;

/** 권한 카탈로그 (코드에 고정된 목록이라 한 번만 받는다) */
export function useCatalog(): Catalog | null {
  const [catalog, setCatalog] = useState<Catalog | null>(cached);
  useEffect(() => {
    if (cached) return;
    api<Catalog>("/api/admin/permissions").then((c) => {
      cached = c;
      setCatalog(c);
    });
  }, []);
  return catalog;
}
