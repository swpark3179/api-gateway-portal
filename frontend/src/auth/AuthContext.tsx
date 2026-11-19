import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from "react";
import { api, ApiError, UNAUTHORIZED_EVENT } from "../lib/http";
import { requestKnoxSso, resolveAgentUrl } from "../lib/knoxSso";
import type { Me, SsoConfig } from "../lib/types";

export type LoginStep = "config" | "agent" | "server";

interface AuthState {
  /** undefined = 확인 중, null = 로그인 안 됨 */
  me: Me | null | undefined;
  /**
   * 사용자가 직접 로그아웃했는가. 로그인 화면은 들어오면 자동으로 SSO 로그인을 시도하는데,
   * 로그아웃 직후에는 그러면 안 되므로 이 값으로 구분한다. (세션 만료로 401 이 난 경우는 false → 조용히 재로그인)
   */
  loggedOut: boolean;
  login: (onStep?: (step: LoginStep) => void) => Promise<Me>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [me, setMe] = useState<Me | null | undefined>(undefined);
  const [loggedOut, setLoggedOut] = useState(false);

  useEffect(() => {
    api<Me>("/api/auth/me", { silent401: true })
      .then(setMe)
      .catch(() => setMe(null));
    const onUnauthorized = () => setMe(null);
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized);
  }, []);

  const login = useCallback(async (onStep?: (step: LoginStep) => void) => {
    onStep?.("config");
    const config = await api<SsoConfig>("/api/auth/config", { silent401: true });

    onStep?.("agent");
    const payload = await requestKnoxSso(config.systemId, resolveAgentUrl(config.agentUrl), config.agentTimeoutMs || 5000);

    onStep?.("server");
    let user: Me;
    try {
      user = await api<Me>("/api/auth/login", { method: "POST", body: payload, silent401: true });
    } catch (e) {
      // CSRF 토큰이 만료됐으면 새로 받아 한 번만 다시 시도한다
      if (e instanceof ApiError && e.code === "CSRF") {
        await api<SsoConfig>("/api/auth/config", { silent401: true });
        user = await api<Me>("/api/auth/login", { method: "POST", body: payload, silent401: true });
      } else {
        throw e;
      }
    }
    setLoggedOut(false);
    setMe(user);
    return user;
  }, []);

  const logout = useCallback(async () => {
    try {
      await api<void>("/api/auth/logout", { method: "POST", silent401: true });
    } finally {
      setLoggedOut(true);
      setMe(null);
    }
  }, []);

  return <AuthContext.Provider value={{ me, loggedOut, login, logout }}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}

/** 로그인한 화면에서만 쓴다 (RequireAuth 아래) */
export function useMe(): Me {
  const { me } = useAuth();
  if (!me) throw new Error("not logged in");
  return me;
}
