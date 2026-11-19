import { createContext, useCallback, useContext, useRef, useState, type ReactNode } from "react";

type Kind = "info" | "error";
interface ToastState {
  id: number;
  message: string;
  kind: Kind;
  leaving?: boolean;
}

const ToastContext = createContext<(message: string, kind?: Kind) => void>(() => {});

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toast, setToast] = useState<ToastState | null>(null);
  const seq = useRef(0);
  const show = useCallback((message: string, kind: Kind = "info") => {
    const id = ++seq.current;
    setToast({ id, message, kind });
    const ttl = kind === "error" ? 5000 : 2500;
    window.setTimeout(() => setToast((t) => (t && t.id === id ? { ...t, leaving: true } : t)), ttl - 200);
    window.setTimeout(() => setToast((t) => (t && t.id === id ? null : t)), ttl);
  }, []);
  return (
    <ToastContext.Provider value={show}>
      {children}
      {toast && (
        <div key={toast.id} className={`toast${toast.kind === "error" ? " error" : ""}${toast.leaving ? " leaving" : ""}`} role="status">
          {toast.message}
        </div>
      )}
    </ToastContext.Provider>
  );
}

export const useToast = () => useContext(ToastContext);
