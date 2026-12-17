import { useState, type ReactNode } from "react";
import { copyText } from "./clipboard";

/**
 * AI 답변 스타일 템플릿 — 마크다운 일부 + 포털 전용 문법을 React 요소로만 그린다 (HTML 을 끼워 넣지 않는다).
 *
 *  블록: ```lang 코드(머리줄 · 복사 · json/yaml/bash 색) · ### / #### 제목 · 표 · 목록 · 점검표(- [ ] / - [x])
 *        > 인용 · > [!NOTE|TIP|WARNING|CAUTION] 강조 상자 · --- 구분선 · -# 작은 글씨
 *  인라인: `코드` · **굵게** · ==형광== · [링크](https://…) · 배지 :ok[…] :warn[…] :err[…] :info[…] :dev[…] :prod[…]
 *  ```portal-action 블록은 renderAction 으로 넘긴다 (제안 카드 · 조회 칩).
 *  스트리밍 중 닫히지 않은 코드 블록은 끝까지 코드로 본다 (complete=false).
 */
export interface MarkdownProps {
  text: string;
  renderAction?: (body: string, complete: boolean, index: number) => ReactNode;
}

export function Markdown({ text, renderAction }: MarkdownProps) {
  return <div className="md">{blocks(text, renderAction)}</div>;
}

const CALLOUT: Record<string, { label: string; icon: string; cls?: string }> = {
  NOTE: { label: "참고", icon: "i" },
  TIP: { label: "팁", icon: "✓" },
  WARNING: { label: "주의", icon: "!" },
  CAUTION: { label: "위험", icon: "!" },
  IMPORTANT: { label: "중요", icon: "★" },
  // llm-wiki 상태 상자 (개정 · 충돌 · 미확인 · 미정)
  SUPERSEDED: { label: "이전 값 (대체됨)", icon: "↺", cls: "note" },
  CONTESTED: { label: "출처 간 충돌", icon: "!", cls: "warning" },
  UNCONFIRMED: { label: "미확인", icon: "?", cls: "note" },
  TODO: { label: "미정", icon: "…", cls: "tip" },
};

const LIST_RE = /^\s*([-*+]|\d+[.)])\s+/;
const TABLE_RE = /^\s*\|.*\|\s*$/;
const TABLE_SEP_RE = /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/;

function blocks(text: string, renderAction?: MarkdownProps["renderAction"]): ReactNode[] {
  const lines = text.replace(/\r\n/g, "\n").split("\n");
  const out: ReactNode[] = [];
  let i = 0;
  let key = 0;
  let actionIndex = 0;
  const k = () => key++;
  while (i < lines.length) {
    const line = lines[i];
    const fence = line.match(/^\s*```\s*([\w+.-]*)\s*$/);
    if (fence) {
      const lang = fence[1].toLowerCase();
      const body: string[] = [];
      i++;
      while (i < lines.length && !/^\s*```\s*$/.test(lines[i])) body.push(lines[i++]);
      const complete = i < lines.length;
      i++; // 닫는 ```
      if (lang === "portal-action" && renderAction) {
        out.push(<div key={k()}>{renderAction(body.join("\n"), complete, actionIndex++)}</div>);
      } else {
        out.push(<CodeBlock key={k()} lang={lang} code={body.join("\n")} />);
      }
      continue;
    }
    if (!line.trim()) {
      i++;
      continue;
    }
    if (/^\s*(-{3,}|\*{3,}|_{3,})\s*$/.test(line)) {
      out.push(<hr key={k()} />);
      i++;
      continue;
    }
    const h = line.match(/^(#{1,6})\s+(.*)$/);
    if (h) {
      const level = h[1].length <= 3 ? 3 : 4;
      out.push(level === 3 ? <h3 key={k()}>{inline(h[2])}</h3> : <h4 key={k()}>{inline(h[2])}</h4>);
      i++;
      continue;
    }
    if (/^\s*-#\s+/.test(line)) {
      const small: string[] = [];
      while (i < lines.length && /^\s*-#\s+/.test(lines[i])) small.push(lines[i++].replace(/^\s*-#\s+/, ""));
      out.push(
        <p key={k()} className="md-small">
          {small.map((s, j) => (
            <span key={j}>
              {j > 0 && <br />}
              {inline(s)}
            </span>
          ))}
        </p>,
      );
      continue;
    }
    if (TABLE_RE.test(line) && i + 1 < lines.length && TABLE_SEP_RE.test(lines[i + 1])) {
      const head = cells(line);
      const align = cells(lines[i + 1]).map((c) => (/^:-+:$/.test(c) ? "center" : /-:$/.test(c) ? "right" : undefined));
      i += 2;
      const rows: string[][] = [];
      while (i < lines.length && TABLE_RE.test(lines[i])) rows.push(cells(lines[i++]));
      out.push(
        <div key={k()} className="md-table">
          <table>
            <thead>
              <tr>{head.map((c, j) => <th key={j} style={{ textAlign: align[j] }}>{inline(c)}</th>)}</tr>
            </thead>
            <tbody>
              {rows.map((r, ri) => (
                <tr key={ri}>{head.map((_, j) => <td key={j} style={{ textAlign: align[j] }}>{inline(r[j] ?? "")}</td>)}</tr>
              ))}
            </tbody>
          </table>
        </div>,
      );
      continue;
    }
    if (LIST_RE.test(line)) {
      const ordered = /^\s*\d+[.)]\s+/.test(line);
      const items: string[] = [];
      while (i < lines.length && LIST_RE.test(lines[i]) && /^\s*\d+[.)]\s+/.test(lines[i]) === ordered) {
        let item = lines[i].replace(LIST_RE, "");
        i++;
        // 들여쓴 이어지는 줄은 같은 항목
        while (i < lines.length && /^\s{2,}\S/.test(lines[i]) && !LIST_RE.test(lines[i])) item += " " + lines[i++].trim();
        items.push(item);
      }
      const checklist = !ordered && items.every((t) => /^\[( |x|X)\]\s/.test(t));
      if (checklist) {
        out.push(
          <ul key={k()} className="md-check">
            {items.map((t, j) => {
              const done = /^\[(x|X)\]/.test(t);
              return (
                <li key={j} className={done ? "done" : ""}>
                  <span className="box" aria-hidden>{done ? "✓" : ""}</span>
                  <span>{inline(t.replace(/^\[( |x|X)\]\s/, ""))}</span>
                </li>
              );
            })}
          </ul>,
        );
      } else {
        const List = ordered ? "ol" : "ul";
        out.push(<List key={k()}>{items.map((t, j) => <li key={j}>{inline(t)}</li>)}</List>);
      }
      continue;
    }
    if (/^\s*>/.test(line)) {
      const quote: string[] = [];
      while (i < lines.length && /^\s*>/.test(lines[i])) quote.push(lines[i++].replace(/^\s*>\s?/, ""));
      const kind = quote[0]?.match(/^\[!(NOTE|TIP|WARNING|CAUTION|IMPORTANT|SUPERSEDED|CONTESTED|UNCONFIRMED|TODO)\][-+]?\s*(.*)$/i);
      if (kind) {
        const c = kind[1].toUpperCase();
        const rest = [kind[2], ...quote.slice(1)].filter((s) => s.trim() !== "");
        out.push(
          <div key={k()} className={`md-callout ${CALLOUT[c].cls ?? c.toLowerCase()}`} role="note">
            <div className="md-callout-title">
              <span className="ic" aria-hidden>{CALLOUT[c].icon}</span>
              {CALLOUT[c].label}
            </div>
            <div className="md-callout-body">{blocks(rest.join("\n"), renderAction)}</div>
          </div>,
        );
      } else {
        out.push(<blockquote key={k()}>{blocks(quote.join("\n"), renderAction)}</blockquote>);
      }
      continue;
    }
    const para: string[] = [];
    while (
      i < lines.length &&
      lines[i].trim() &&
      !/^\s*```/.test(lines[i]) &&
      !/^#{1,6}\s/.test(lines[i]) &&
      !LIST_RE.test(lines[i]) &&
      !/^\s*>/.test(lines[i]) &&
      !/^\s*-#\s/.test(lines[i]) &&
      !/^\s*(-{3,}|\*{3,})\s*$/.test(lines[i]) &&
      !TABLE_RE.test(lines[i])
    ) {
      para.push(lines[i++]);
    }
    if (para.length === 0) {
      // 위 규칙 어디에도 맞지 않는 줄(예: 머리줄 없는 | 표 |) 은 글자 그대로
      para.push(lines[i++]);
    }
    out.push(
      <p key={k()}>
        {para.map((p, j) => (
          <span key={j}>
            {j > 0 && <br />}
            {inline(p)}
          </span>
        ))}
      </p>,
    );
  }
  return out;
}

function cells(line: string): string[] {
  return line.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim());
}

const BADGE: Record<string, string> = { ok: "success", warn: "warning", err: "error", info: "info", dev: "info", prod: "warning" };

/** 인라인: `코드` · **굵게** · ==형광== · :배지[글] · [링크](http…) · [[위키 slug|이름]] */
export function inline(text: string): ReactNode[] {
  const out: ReactNode[] = [];
  const re = /(`[^`]+`)|(\*\*[^*]+\*\*)|(==[^=\n]+==)|(:(ok|warn|err|info|dev|prod)\[([^\]\n]{1,40})\])|(\[[^\]]+\]\((https?:\/\/[^\s)]+|\/[^\s)]*)\))|(\[\[([^[\]|#\n]+)(?:#[^[\]|\n]*)?(?:\|([^[\]\n]*))?\]\])/g;
  let last = 0;
  let m: RegExpExecArray | null;
  let key = 0;
  while ((m = re.exec(text))) {
    if (m.index > last) out.push(text.slice(last, m.index));
    if (m[1]) out.push(<code key={key++}>{m[1].slice(1, -1)}</code>);
    else if (m[2]) out.push(<b key={key++}>{m[2].slice(2, -2)}</b>);
    else if (m[3]) out.push(<mark key={key++}>{m[3].slice(2, -2)}</mark>);
    else if (m[4]) {
      out.push(
        <span key={key++} className={`md-badge ${BADGE[m[5]]}${m[5] === "dev" || m[5] === "prod" ? " env" : ""}`}>
          {m[6]}
        </span>,
      );
    } else if (m[7]) {
      const label = m[7].slice(1, m[7].indexOf("]("));
      const href = m[8];
      out.push(
        <a key={key++} href={href} target={href.startsWith("/") ? undefined : "_blank"} rel="noopener noreferrer">
          {label}
        </a>,
      );
    } else if (m[9]) {
      // llm-wiki 링크 — 화면(위키 관리 · AI 창)이 data-wiki-slug 로 눌림을 처리한다
      const slug = m[10].trim();
      out.push(
        <span key={key++} className="md-wikilink" data-wiki-slug={slug} title={`llm-wiki: ${slug}`}>
          {(m[11] ?? "").trim() || slug}
        </span>,
      );
    }
    last = m.index + m[0].length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

// ── 코드 블록 ────────────────────────────────────────────────

const LANG_LABEL: Record<string, string> = { json: "JSON", yaml: "YAML", yml: "YAML", bash: "Bash", sh: "Shell", shell: "Shell", http: "HTTP", text: "텍스트", "": "코드" };

function CodeBlock({ lang, code }: { lang: string; code: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <div className="md-code">
      <div className="md-code-head">
        <span>{LANG_LABEL[lang] ?? lang}</span>
        <button
          type="button"
          onClick={() =>
            void copyText(code).then((ok) => {
              setCopied(ok);
              if (ok) window.setTimeout(() => setCopied(false), 1200);
            })
          }
        >
          {copied ? "복사됨" : "복사"}
        </button>
      </div>
      <pre>
        <code>{highlight(lang, code)}</code>
      </pre>
    </div>
  );
}

/** 아주 단순한 색 입히기 — 키 · 문자열 · 숫자 · 불리언/null · 주석 · 명령/옵션 */
function highlight(lang: string, code: string): ReactNode[] {
  let re: RegExp;
  if (lang === "json") re = /("(?:[^"\\]|\\.)*")(\s*:)?|(-?\b\d+(?:\.\d+)?(?:[eE][+-]?\d+)?\b)|\b(true|false|null)\b/g;
  else if (lang === "yaml" || lang === "yml") re = /(#.*$)|^(\s*-?\s*[\w.-]+)(:)|("(?:[^"\\]|\\.)*"|'[^']*')|(\b\d+(?:\.\d+)?\b)|\b(true|false|null)\b/gm;
  else if (lang === "bash" || lang === "sh" || lang === "shell") re = /(#.*$)|("(?:[^"\\]|\\.)*"|'[^']*')|(\s--?[\w-]+)|^(\s*\w[\w-]*)/gm;
  else return [code];
  const out: ReactNode[] = [];
  let last = 0;
  let key = 0;
  let m: RegExpExecArray | null;
  const push = (cls: string, s: string) => out.push(<span key={key++} className={cls}>{s}</span>);
  while ((m = re.exec(code))) {
    if (m[0] === "") {
      re.lastIndex++;
      continue;
    }
    if (m.index > last) out.push(code.slice(last, m.index));
    if (lang === "json") {
      if (m[1] && m[2]) {
        push("tk-key", m[1]);
        out.push(m[2]);
      } else if (m[1]) push("tk-str", m[1]);
      else if (m[3]) push("tk-num", m[3]);
      else if (m[4]) push("tk-bool", m[4]);
    } else if (lang === "yaml" || lang === "yml") {
      if (m[1]) push("tk-com", m[1]);
      else if (m[2]) {
        push("tk-key", m[2]);
        out.push(m[3]);
      } else if (m[4]) push("tk-str", m[4]);
      else if (m[5]) push("tk-num", m[5]);
      else if (m[6]) push("tk-bool", m[6]);
    } else {
      if (m[1]) push("tk-com", m[1]);
      else if (m[2]) push("tk-str", m[2]);
      else if (m[3]) push("tk-opt", m[3]);
      else if (m[4]) push("tk-cmd", m[4]);
    }
    last = m.index + m[0].length;
  }
  if (last < code.length) out.push(code.slice(last));
  return out;
}
