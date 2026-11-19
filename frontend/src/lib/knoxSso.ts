/**
 * Knox SSO 브라우저 측 처리 (sso-login 의 static/js/knox-sso.js 를 TypeScript 로 옮김).
 *
 * 흐름: 사용자 PC 의 Knox SSO Agent(wss://localhost:29283) 에 암호화된 사용자 정보 요청
 *       → {key, userInfo} 수신 → 포털 서버(/api/auth/login)로 전달 → 서버가 복호화 후 세션 로그인
 *
 * Agent 응답 형식 (실측)
 *   성공          {"data":"{\"result\":\"success\",\"userInfo\":\"...\",\"key\":\"...\"}","rpcode":"RETURN_SUCCESS"}
 *   미등록 시스템  {"data":"{\"result\":\"fail\",\"errorCode\":\"KT007\",\"errorMsg\":\"...\"}","rpcode":"RETURN_SUCCESS"}
 *   요청 오류      {"detail":"HAVE_NO_DATA" | "NONE_ERROR" | "ERR_JSON_PARSING","rpcode":"ERROR"}
 * data 는 "문자열로 된 JSON" 이라 두 번 파싱한다. rpcode 만 보면 KT007 을 놓친다.
 */

export const DEFAULT_AGENT_URL = "wss://localhost:29283";
export const DEFAULT_TIMEOUT_MS = 5000;

export type KnoxSsoErrorCode =
  | "INVALID_ARGUMENT"
  | "AGENT_UNAVAILABLE"
  | "AGENT_TIMEOUT"
  | "AGENT_ERROR"
  | "SSO_FAIL"
  | "INVALID_RESPONSE";

export class KnoxSsoError extends Error {
  readonly code: KnoxSsoErrorCode;
  readonly detail?: unknown;

  constructor(code: KnoxSsoErrorCode, message: string, detail?: unknown) {
    super(message);
    this.name = "KnoxSsoError";
    this.code = code;
    this.detail = detail;
  }
}

export interface AgentPayload {
  key: string;
  userInfo: string;
}

export function buildAgentRequest(systemId: string): string {
  return JSON.stringify({ rqtype: "getknoxsso", token: "", data: systemId });
}

export function parseAgentMessage(raw: unknown): AgentPayload {
  let message: Record<string, unknown>;
  try {
    message = (typeof raw === "string" ? JSON.parse(raw) : raw) as Record<string, unknown>;
  } catch (e) {
    throw new KnoxSsoError("INVALID_RESPONSE", "Knox SSO Agent 응답을 해석할 수 없습니다.", e);
  }
  if (!message || typeof message !== "object") {
    throw new KnoxSsoError("INVALID_RESPONSE", "Knox SSO Agent 응답 형식이 올바르지 않습니다.");
  }
  if (message.rpcode !== "RETURN_SUCCESS") {
    throw new KnoxSsoError("AGENT_ERROR", `Knox SSO Agent 오류: ${String(message.detail || message.rpcode || "UNKNOWN")}`, {
      rpcode: message.rpcode,
      detail: message.detail,
    });
  }

  let data = message.data as unknown;
  if (typeof data === "string") {
    try {
      data = JSON.parse(data);
    } catch (e) {
      throw new KnoxSsoError("INVALID_RESPONSE", "Knox SSO Agent 응답(data)을 해석할 수 없습니다.", e);
    }
  }
  if (!data || typeof data !== "object") {
    throw new KnoxSsoError("INVALID_RESPONSE", "Knox SSO Agent 응답에 data 가 없습니다.");
  }
  const d = data as Record<string, unknown>;
  if (d.result !== "success") {
    const code = d.errorCode ? ` (${String(d.errorCode)})` : "";
    throw new KnoxSsoError("SSO_FAIL", `Knox SSO 사용자 정보 조회 실패: ${String(d.errorMsg || d.result || "UNKNOWN")}${code}`, {
      result: d.result,
      errorCode: d.errorCode,
      errorMsg: d.errorMsg,
    });
  }
  if (typeof d.key !== "string" || typeof d.userInfo !== "string" || !d.key || !d.userInfo) {
    throw new KnoxSsoError("INVALID_RESPONSE", "Knox SSO Agent 응답에 key/userInfo 가 없습니다.");
  }
  return { key: d.key, userInfo: d.userInfo };
}

/** '/' 로 시작하는 상대 경로(mock agent)는 현재 페이지 기준 ws(s):// 주소로 바꾼다. */
export function resolveAgentUrl(url: string | undefined, loc: Location = window.location): string {
  if (!url) return DEFAULT_AGENT_URL;
  if (url.startsWith("/")) {
    const protocol = loc.protocol === "https:" ? "wss:" : "ws:";
    return `${protocol}//${loc.host}${url}`;
  }
  return url;
}

/** 로컬 Knox SSO Agent 에 암호화된 사용자 정보를 요청한다. */
export function requestKnoxSso(systemId: string, agentUrl = DEFAULT_AGENT_URL, timeoutMs = DEFAULT_TIMEOUT_MS): Promise<AgentPayload> {
  return new Promise((resolve, reject) => {
    if (!systemId) {
      reject(new KnoxSsoError("INVALID_ARGUMENT", "systemId 가 필요합니다."));
      return;
    }

    let settled = false;
    let socket: WebSocket | null = null;
    const finish = (fn: () => void) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      if (socket) {
        socket.onopen = socket.onmessage = socket.onerror = socket.onclose = null;
        try {
          socket.close();
        } catch {
          /* ignore */
        }
      }
      fn();
    };

    const timer = window.setTimeout(
      () => finish(() => reject(new KnoxSsoError("AGENT_TIMEOUT", `Knox SSO Agent 응답이 없습니다. (${timeoutMs}ms 초과)`))),
      timeoutMs,
    );

    try {
      socket = new WebSocket(agentUrl);
    } catch (e) {
      finish(() => reject(new KnoxSsoError("AGENT_UNAVAILABLE", `Knox SSO Agent 주소가 올바르지 않습니다: ${agentUrl}`, e)));
      return;
    }

    socket.onopen = () => socket?.send(buildAgentRequest(systemId));
    socket.onmessage = (event) => {
      try {
        const payload = parseAgentMessage(event.data);
        finish(() => resolve(payload));
      } catch (e) {
        finish(() => reject(e));
      }
    };
    socket.onerror = () =>
      finish(() =>
        reject(new KnoxSsoError("AGENT_UNAVAILABLE", "Knox SSO Agent 에 연결할 수 없습니다. Knox Portal 실행 및 로그인 상태를 확인하세요.")),
      );
    socket.onclose = (event) =>
      finish(() => reject(new KnoxSsoError("AGENT_UNAVAILABLE", `Knox SSO Agent 연결이 응답 전에 종료되었습니다. (code=${event.code})`)));
  });
}
