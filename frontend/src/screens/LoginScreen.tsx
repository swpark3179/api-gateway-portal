import { useCallback, useEffect, useRef, useState } from "react";
import { Navigate, useNavigate, useSearchParams } from "react-router";
import { useAuth, type LoginStep } from "../auth/AuthContext";
import { IconAlert, IconCheck } from "../components/Icons";
import { ApiError } from "../lib/http";
import { KnoxSsoError } from "../lib/knoxSso";

const STEPS: { key: LoginStep; label: string }[] = [
  { key: "config", label: "로그인 설정 확인" },
  { key: "agent", label: "Knox SSO Agent 에서 사용자 정보 받기" },
  { key: "server", label: "포털 서버에서 사용자 확인" },
];

interface Failure {
  step: LoginStep;
  title: string;
  hint: string;
}

/** 실패 원인별 안내 */
function describe(step: LoginStep, e: unknown): Failure {
  if (e instanceof KnoxSsoError) {
    switch (e.code) {
      case "AGENT_UNAVAILABLE":
        return {
          step,
          title: "Knox SSO Agent 에 연결할 수 없습니다.",
          hint: "사내 PC 에서 Knox Portal 이 실행 중이고 로그인되어 있는지 확인한 뒤 다시 시도하세요.",
        };
      case "AGENT_TIMEOUT":
        return { step, title: "Knox SSO Agent 가 응답하지 않습니다.", hint: "Knox Portal 을 다시 실행한 뒤 시도하세요." };
      case "SSO_FAIL":
        return {
          step,
          title: e.message,
          hint: "이 포털의 시스템 ID 가 Knox 에 등록되지 않았을 수 있습니다 (KT007). 포털 관리자에게 문의하세요.",
        };
      default:
        return { step, title: e.message, hint: "잠시 후 다시 시도하세요." };
    }
  }
  if (e instanceof ApiError) {
    if (e.code === "NOT_REGISTERED") {
      return {
        step,
        title: "포털 사용자로 등록되지 않은 계정입니다.",
        hint: `포털 관리자에게 EPID '${e.message.match(/EPID: ([^,)]+)/)?.[1] ?? ""}' (Knox ID '${e.message.match(/Knox ID: ([^)]+)\)/)?.[1] ?? ""}') 의 사용자 등록을 요청하세요. 등록되면 다시 로그인할 수 있습니다.`,
      };
    }
    if (e.code === "SSO_REJECTED") {
      return {
        step,
        title: "포털 서버가 Knox 사용자 정보를 확인하지 못했습니다.",
        hint: "Knox Portal 에 다시 로그인한 뒤 시도하세요. 계속되면 포털 관리자에게 문의하세요.",
      };
    }
    return { step, title: e.message, hint: "잠시 후 다시 시도하세요." };
  }
  return { step, title: "로그인 중 알 수 없는 오류가 발생했습니다.", hint: String(e) };
}

/**
 * 최초 화면. 로그인 방법은 Knox SSO 하나뿐이다.
 * 들어오면 자동으로 시도한다 (로그아웃 직후 `?loggedOut=1` 일 때만 버튼을 눌러야 한다).
 */
export default function LoginScreen() {
  const { me, login, loggedOut: justLoggedOut } = useAuth();
  const navigate = useNavigate();
  const [params] = useSearchParams();
  const next = safeNext(params.get("next"));
  const loggedOut = justLoggedOut || params.get("loggedOut") === "1";

  const [running, setRunning] = useState(false);
  const [step, setStep] = useState<LoginStep | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const started = useRef(false);

  const run = useCallback(async () => {
    setRunning(true);
    setFailure(null);
    let current: LoginStep = "config";
    try {
      await login((s) => {
        current = s;
        setStep(s);
      });
      navigate(next, { replace: true });
    } catch (e) {
      setFailure(describe(current, e));
    } finally {
      setRunning(false);
    }
  }, [login, navigate, next]);

  useEffect(() => {
    if (me === null && !loggedOut && !started.current) {
      started.current = true;
      void run();
    }
  }, [me, loggedOut, run]);

  if (me) return <Navigate to={next} replace />;

  const stepIndex = step ? STEPS.findIndex((s) => s.key === step) : -1;

  return (
    <div className="login-wrap">
      <div className="card-surface login-card">
        <div>
          <span className="brand">
            API Gateway<span className="dot">·</span>
            <span className="x">Portal</span>
            <span className="pill" />
          </span>
          <p className="page-sub">중공업 IT파트 3세대 API 관리 포털</p>
        </div>

        {loggedOut && !running && !failure && stepIndex < 0 && (
          <div className="notice success">로그아웃되었습니다.</div>
        )}

        {(running || failure || stepIndex >= 0) && (
          <div className="login-steps">
            {STEPS.map((s, i) => {
              const failedHere = failure && failure.step === s.key;
              const done = !failedHere && (i < stepIndex || (!running && !failure && i <= stepIndex));
              const active = running && i === stepIndex;
              return (
                <div key={s.key} className={"login-step" + (failedHere ? " fail" : done ? " done" : active ? " active" : "")}>
                  <span className="ic">
                    {failedHere ? <IconAlert size={16} /> : done ? <IconCheck size={16} /> : active ? <span className="spinner" /> : "·"}
                  </span>
                  {s.label}
                </div>
              );
            })}
          </div>
        )}

        {failure && (
          <div className="notice error" role="alert">
            <div>
              <b>{failure.title}</b>
              <div>{failure.hint}</div>
            </div>
          </div>
        )}

        <button className="btn lg solid-primary" onClick={() => void run()} disabled={running || me === undefined}>
          {running ? "Knox SSO 로그인 중…" : failure ? "다시 시도" : "Knox SSO 로그인"}
        </button>

        <div className="login-foot">
          이 포털은 사내 Knox SSO 로만 로그인할 수 있습니다. Windows 사내 PC 에서 Knox Portal 에 로그인된 상태여야 합니다.
        </div>
      </div>
    </div>
  );
}

/** 외부 주소로 튀지 않도록 같은 사이트 경로만 허용 */
function safeNext(raw: string | null): string {
  if (!raw || !raw.startsWith("/") || raw.startsWith("//") || raw.startsWith("/login")) return "/consumers";
  return raw;
}
