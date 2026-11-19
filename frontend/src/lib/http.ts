import type { ApiErrorBody } from "./types";

/**
 * 포털 API 호출 래퍼.
 *
 * - 세션 쿠키로 인증한다 (`credentials: same-origin`).
 * - 변경 요청(POST/PUT/DELETE)에는 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 붙인다 (Spring Security CSRF).
 * - 401 이면 `portal:unauthorized` 이벤트를 보내 앱이 로그인 화면으로 가게 한다 (세션 만료 → Knox 로 조용히 재로그인).
 */

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly body: ApiErrorBody | null;

  constructor(status: number, body: ApiErrorBody | null, fallback: string) {
    super(body?.message || fallback);
    this.name = "ApiError";
    this.status = status;
    this.code = body?.error || `HTTP_${status}`;
    this.body = body;
  }
}

export const UNAUTHORIZED_EVENT = "portal:unauthorized";

function csrfToken(): string | null {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
  return m ? decodeURIComponent(m[1]) : null;
}

interface Options {
  method?: "GET" | "POST" | "PUT" | "DELETE";
  body?: unknown;
  /** 401 이어도 로그인 화면 이동 이벤트를 보내지 않는다 (앱 시작 시 /me 확인, 로그인 요청 등) */
  silent401?: boolean;
}

export async function api<T>(path: string, { method = "GET", body, silent401 }: Options = {}): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (method !== "GET") {
    let token = csrfToken();
    if (!token) {
      // 쿠키가 아직 없으면 아무 GET 이나 한 번 보내 발급받는다
      await fetch("/api/auth/config", { credentials: "same-origin" }).catch(() => undefined);
      token = csrfToken();
    }
    if (token) headers["X-XSRF-TOKEN"] = token;
  }

  let res: Response;
  try {
    res = await fetch(path, {
      method,
      headers,
      credentials: "same-origin",
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, null, "서버에 연결할 수 없습니다. 네트워크 상태를 확인하세요.");
  }

  if (res.status === 204) return undefined as T;

  let parsed: unknown = null;
  const text = await res.text();
  if (text) {
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = null;
    }
  }

  if (!res.ok) {
    if (res.status === 401 && !silent401) {
      window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
    }
    const errBody = parsed && typeof parsed === "object" && "error" in parsed ? (parsed as ApiErrorBody) : null;
    throw new ApiError(res.status, errBody, `요청에 실패했습니다. (HTTP ${res.status})`);
  }
  return parsed as T;
}

/** SSE 이벤트 하나 (event: name / data: JSON) */
export interface StreamEvent {
  event: string;
  data: Record<string, unknown>;
}

/**
 * POST 로 text/event-stream 을 받는다 (EventSource 는 POST·CSRF 헤더를 못 쓴다).
 * 서버가 스트림을 시작하기 전에 JSON 오류(400·403·429 등)로 답하면 ApiError 를 던진다.
 */
export async function apiStream(path: string, body: unknown, onEvent: (e: StreamEvent) => void, signal?: AbortSignal): Promise<void> {
  let token = csrfToken();
  if (!token) {
    await fetch("/api/auth/config", { credentials: "same-origin" }).catch(() => undefined);
    token = csrfToken();
  }
  const headers: Record<string, string> = { Accept: "text/event-stream, application/json", "Content-Type": "application/json" };
  if (token) headers["X-XSRF-TOKEN"] = token;
  let res: Response;
  try {
    res = await fetch(path, { method: "POST", headers, credentials: "same-origin", body: JSON.stringify(body), signal });
  } catch (e) {
    if (signal?.aborted) return;
    throw new ApiError(0, null, "서버에 연결할 수 없습니다. 네트워크 상태를 확인하세요.");
  }
  if (!res.ok || !(res.headers.get("content-type") ?? "").includes("text/event-stream")) {
    if (res.status === 401) window.dispatchEvent(new CustomEvent(UNAUTHORIZED_EVENT));
    let parsed: ApiErrorBody | null = null;
    try {
      parsed = (await res.json()) as ApiErrorBody;
    } catch {
      parsed = null;
    }
    throw new ApiError(res.status, parsed && "error" in parsed ? parsed : null, `요청에 실패했습니다. (HTTP ${res.status})`);
  }
  const reader = res.body!.getReader();
  const decoder = new TextDecoder();
  let buf = "";
  const flush = (block: string) => {
    let event = "message";
    const data: string[] = [];
    for (const line of block.split(/\r?\n/)) {
      if (line.startsWith("event:")) event = line.slice(6).trim();
      else if (line.startsWith("data:")) data.push(line.slice(5).replace(/^ /, ""));
    }
    if (!data.length) return;
    try {
      onEvent({ event, data: JSON.parse(data.join("\n")) as Record<string, unknown> });
    } catch {
      /* JSON 이 아닌 줄은 무시 */
    }
  };
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });
      let i: number;
      while ((i = buf.search(/\r?\n\r?\n/)) >= 0) {
        const m = buf.slice(i).match(/^\r?\n\r?\n/)!;
        flush(buf.slice(0, i));
        buf = buf.slice(i + m[0].length);
      }
    }
    if (buf.trim()) flush(buf);
  } catch (e) {
    if (signal?.aborted) return;
    throw new ApiError(0, null, "답변을 받는 중 연결이 끊겼습니다.");
  }
}
