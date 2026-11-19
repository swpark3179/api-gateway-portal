import { useCallback, useEffect, useState } from "react";
import { api, ApiError } from "./http";
import type { Env } from "./types";

/**
 * 환경별 게이트웨이 목록 (GET /api/gateways/{env}/{resource}). 환경을 바꿔도 이전 환경 결과를 들고 있어 탭 건수에 쓴다.
 * 서버에 30초 캐시가 있어 화면을 여러 번 열어도 게이트웨이를 매번 부르지 않는다.
 */
export function useGatewayList<L>(resource: string, env: Env) {
  const [data, setData] = useState<Partial<Record<Env, L>>>({});
  const [error, setError] = useState<Partial<Record<Env, ApiError>>>({});
  const [loading, setLoading] = useState(false);

  const load = useCallback(
    async (refresh: boolean) => {
      setLoading(true);
      try {
        const list = await api<L>(`/api/gateways/${env}/${resource}${refresh ? "?refresh=true" : ""}`);
        setData((d) => ({ ...d, [env]: list }));
        setError((e) => ({ ...e, [env]: undefined }));
      } catch (e) {
        if (e instanceof ApiError && e.status !== 401) setError((prev) => ({ ...prev, [env]: e }));
      } finally {
        setLoading(false);
      }
    },
    [resource, env],
  );

  useEffect(() => {
    void load(false);
  }, [load]);

  return { list: data[env], all: data, error: error[env], loading, reload: () => load(true) };
}

/** 다른 화면의 목록을 보조로 읽는다 (실패해도 조용히 빈 값) */
export function useAuxList<L>(resource: string, env: Env): L | undefined {
  const [data, setData] = useState<Partial<Record<Env, L>>>({});
  useEffect(() => {
    api<L>(`/api/gateways/${env}/${resource}`)
      .then((l) => setData((d) => ({ ...d, [env]: l })))
      .catch(() => undefined);
  }, [resource, env]);
  return data[env];
}
