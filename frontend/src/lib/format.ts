const pad = (n: number) => String(n).padStart(2, "0");

function fmt(d: Date, withSeconds = false): string {
  const base = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
  return withSeconds ? `${base}:${pad(d.getSeconds())}` : base;
}

/** ISO 문자열 → `2026-11-19 14:22` (로컬 시각). 없으면 — */
export function fmtIso(iso: string | null | undefined, withSeconds = false): string {
  if (!iso) return "—";
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? "—" : fmt(d, withSeconds);
}

/** epoch 초 → `2026-11-19 14:22`. 없으면 — */
export function fmtEpoch(sec: number | null | undefined): string {
  if (sec == null) return "—";
  return fmt(new Date(sec * 1000));
}

/** 오늘이면 시:분:초, 아니면 날짜까지 */
export function fmtClock(iso: string | null | undefined): string {
  if (!iso) return "—";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "—";
  const today = new Date();
  const sameDay = d.toDateString() === today.toDateString();
  return sameDay ? `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}` : fmt(d, true);
}

export const grantKey = (code: string, env: string) => `${code}@${env}`;
