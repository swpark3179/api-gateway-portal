import type { ReactNode } from "react";

export function Loading({ message = "불러오는 중…" }: { message?: string }) {
  return (
    <div className="state-block loading" role="status">
      <div className="spinner" />
      <div className="msg">{message}</div>
    </div>
  );
}

export function Empty({ title, message, children }: { title?: string; message?: string; children?: ReactNode }) {
  return (
    <div className="state-block">
      {title && <div className="title">{title}</div>}
      {message && <div className="msg">{message}</div>}
      {children}
    </div>
  );
}

export function Notice({ kind = "info", children }: { kind?: "info" | "warning" | "error" | "success"; children: ReactNode }) {
  return (
    <div className={`notice ${kind}`}>
      <div className="notice-body">{children}</div>
    </div>
  );
}
