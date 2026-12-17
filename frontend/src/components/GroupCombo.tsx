import { useEffect, useId, useMemo, useRef, useState } from "react";
import { IconX } from "./Icons";

/**
 * 권한그룹 콤보박스 — 고른 그룹은 칩으로, 입력하면 후보를 걸러 보여 주고, 목록에 없으면 새 그룹으로 추가한다.
 *
 *  - 모양은 select.text-input 과 같다 (테두리 · 오른쪽 화살표 · 포커스).
 *  - ↑/↓ 로 고르고 Enter 로 넣는다. Esc 는 닫기, 빈 칸에서 Backspace 는 마지막 칩 빼기.
 *  - 콤마 · 공백을 치면 그때까지 쓴 글을 그룹으로 넣는다 (여러 개 붙여 넣기 가능).
 */
interface Props {
  value: string[];
  onChange: (next: string[]) => void;
  /** 후보 (Consumer 그룹 · 다른 Route 가 쓰는 그룹) */
  options: string[];
  readOnly?: boolean;
  changed?: boolean;
  placeholder?: string;
  /** 입력칸 이름 (화면 읽기 프로그램) */
  ariaLabel?: string;
}

type Item = { kind: "pick"; value: string } | { kind: "create"; value: string };

function highlight(text: string, q: string) {
  if (!q) return text;
  const i = text.toLowerCase().indexOf(q.toLowerCase());
  if (i < 0) return text;
  return (
    <>
      {text.slice(0, i)}
      <mark>{text.slice(i, i + q.length)}</mark>
      {text.slice(i + q.length)}
    </>
  );
}

export default function GroupCombo({ value, onChange, options, readOnly, changed, placeholder, ariaLabel = "권한그룹 입력" }: Props) {
  const [text, setText] = useState("");
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const inputRef = useRef<HTMLInputElement>(null);
  const rootRef = useRef<HTMLDivElement>(null);
  const listId = useId();

  const q = text.trim();
  const items: Item[] = useMemo(() => {
    const picks = options
      .filter((o) => !value.includes(o))
      .filter((o) => !q || o.toLowerCase().includes(q.toLowerCase()))
      .sort((a, b) => {
        // 앞부분이 맞는 것을 먼저
        const as = a.toLowerCase().startsWith(q.toLowerCase()) ? 0 : 1;
        const bs = b.toLowerCase().startsWith(q.toLowerCase()) ? 0 : 1;
        return as - bs || a.localeCompare(b);
      })
      .map((v): Item => ({ kind: "pick", value: v }));
    const exists = q && (options.some((o) => o === q) || value.includes(q));
    return q && !exists ? [...picks, { kind: "create", value: q }] : picks;
  }, [options, value, q]);

  useEffect(() => setActive(0), [q, open]);

  // 바깥을 누르면 닫는다
  useEffect(() => {
    if (!open) return;
    const h = (e: MouseEvent) => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", h);
    return () => document.removeEventListener("mousedown", h);
  }, [open]);

  const add = (raw: string[]) => {
    const next = [...value];
    for (const g of raw.map((s) => s.trim()).filter(Boolean)) if (!next.includes(g)) next.push(g);
    if (next.length !== value.length) onChange(next);
    setText("");
  };
  const remove = (g: string) => onChange(value.filter((x) => x !== g));

  const choose = (it: Item | undefined) => {
    if (it) add([it.value]);
    else if (q) add([q]);
    inputRef.current?.focus();
  };

  if (readOnly) {
    return (
      <div className={"combo-box readonly" + (changed ? " changed" : "")}>
        {value.length === 0 && <span className="muted" style={{ fontSize: 13 }}>없음</span>}
        {value.map((g) => (
          <span key={g} className="chip-tag" style={{ paddingRight: 8 }}>
            {g}
          </span>
        ))}
      </div>
    );
  }

  return (
    <div className={"combo" + (open ? " open" : "")} ref={rootRef}>
      <div className={"combo-box" + (changed ? " changed" : "")} onMouseDown={(e) => {
        if (e.target === e.currentTarget) {
          e.preventDefault();
          inputRef.current?.focus();
          setOpen((o) => !o);
        }
      }}>
        {value.map((g) => (
          <span key={g} className="chip-tag">
            {g}
            <button type="button" onClick={() => remove(g)} title={`${g} 빼기`} aria-label={`${g} 빼기`}>
              <IconX size={12} />
            </button>
          </span>
        ))}
        <input
          ref={inputRef}
          value={text}
          role="combobox"
          aria-label={ariaLabel}
          aria-expanded={open}
          aria-controls={listId}
          aria-autocomplete="list"
          placeholder={value.length ? "" : placeholder ?? "그룹 검색 또는 새 그룹 입력"}
          onFocus={() => setOpen(true)}
          onChange={(e) => {
            const v = e.target.value;
            setOpen(true);
            // 콤마·공백으로 끝나면 지금까지 쓴 것을 그룹으로 넣는다 (붙여 넣은 여러 개 포함)
            if (/[,\s]/.test(v)) {
              const parts = v.split(/[,\s]+/);
              const rest = /[,\s]$/.test(v) ? "" : parts.pop() ?? "";
              add(parts);
              setText(rest);
            } else setText(v);
          }}
          onKeyDown={(e) => {
            if (e.key === "ArrowDown") {
              e.preventDefault();
              setOpen(true);
              setActive((a) => Math.min(a + 1, Math.max(items.length - 1, 0)));
            } else if (e.key === "ArrowUp") {
              e.preventDefault();
              setActive((a) => Math.max(a - 1, 0));
            } else if (e.key === "Enter") {
              e.preventDefault();
              if (open && items.length) choose(items[active]);
              else if (q) choose(undefined);
            } else if (e.key === "Escape") {
              setOpen(false);
            } else if (e.key === "Backspace" && !text && value.length) {
              remove(value[value.length - 1]);
            } else if (e.key === "Tab" && q) {
              add([q]);
            }
          }}
          onBlur={() => {
            // 목록을 누르는 중이면 mousedown 에서 처리한다
            if (q) add([q]);
          }}
        />
      </div>
      {open && (
        <div className="combo-pop" role="listbox" id={listId}>
          {items.length === 0 && <div className="combo-empty">{options.length ? "더 고를 그룹이 없습니다. 이름을 입력하면 새 그룹으로 추가합니다." : "후보가 없습니다. 이름을 입력해 추가하세요."}</div>}
          {items.map((it, i) => (
            <div
              key={it.kind + it.value}
              role="option"
              aria-selected={i === active}
              className={"combo-opt" + (i === active ? " active" : "") + (it.kind === "create" ? " create" : "")}
              onMouseEnter={() => setActive(i)}
              onMouseDown={(e) => {
                e.preventDefault();
                choose(it);
              }}
            >
              {it.kind === "create" ? (
                <span>
                  '<b style={{ fontFamily: "var(--font-mono)" }}>{it.value}</b>' 새 그룹으로 추가
                </span>
              ) : (
                <span>{highlight(it.value, q)}</span>
              )}
              {it.kind === "create" && <span className="hint">Enter</span>}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
