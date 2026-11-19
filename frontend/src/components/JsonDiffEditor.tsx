import { useMemo, useRef, type UIEvent } from "react";
import { markLines, type LineMark } from "../lib/lineDiff";

/**
 * 변경 표시가 되는 JSON 편집기.
 *
 * textarea(글자는 투명, 커서만 보임) 뒤에 같은 글꼴·여백의 <pre> 를 깔고, 그 위에 색을 칠한다.
 * 두 겹의 비교를 한다:
 *   원본  → 폼 결과   : 폼 편집 탭에서 바꾼 부분 (보라)
 *   폼 결과 → 현재 글  : JSON 탭에서 직접 바꾼 부분 (주황)
 * 지워진 줄은 그 자리 위쪽에 빨간 선으로 표시한다.
 */
interface Props {
  value: string;
  onChange?: (v: string) => void;
  readOnly?: boolean;
  /** 게이트웨이 원본 (비교 기준) */
  originalText: string;
  /** 폼 편집 결과 — value 와 다르면 그 차이는 JSON 탭에서 직접 바꾼 것 */
  formText: string;
  height?: number;
}

type Kind = "form" | "json" | null;

interface Row {
  text: string;
  kind: Kind;
  range: [number, number] | null;
  del: Kind;
}

export default function JsonDiffEditor({ value, onChange, readOnly, originalText, formText, height = 520 }: Props) {
  const layer = useRef<HTMLPreElement>(null);

  const { rows, delAtEnd } = useMemo(() => {
    const form = markLines(originalText, formText);
    const json = markLines(formText, value);
    const lines = value.split("\n");
    const out: Row[] = lines.map((text, j) => {
      const jm: LineMark = json.marks[j];
      if (jm.changed) return { text, kind: "json", range: jm.range, del: jm.deletedBefore ? "json" : null };
      const fm = jm.from !== null ? form.marks[jm.from] : undefined;
      const del: Kind = jm.deletedBefore ? "json" : fm?.deletedBefore ? "form" : null;
      if (fm?.changed) return { text, kind: "form", range: fm.range, del };
      return { text, kind: null, range: null, del };
    });
    const delAtEnd: Kind = json.deletedAtEnd ? "json" : form.deletedAtEnd ? "form" : null;
    return { rows: out, delAtEnd };
  }, [originalText, formText, value]);

  const sync = (e: UIEvent<HTMLTextAreaElement>) => {
    if (layer.current) {
      layer.current.scrollTop = e.currentTarget.scrollTop;
      layer.current.scrollLeft = e.currentTarget.scrollLeft;
    }
  };

  return (
    <div className={"json-editor" + (readOnly ? " readonly" : "")} style={{ height }}>
      <pre ref={layer} className="json-layer" aria-hidden>
        {rows.map((r, i) => (
          <div
            key={i}
            className={"jl" + (r.kind ? ` ch-${r.kind}` : "") + (r.del ? ` del-${r.del}` : "") +
              (i === rows.length - 1 && delAtEnd ? ` del-end-${delAtEnd}` : "")}
          >
            {r.kind && r.range && r.range[1] > r.range[0] ? (
              <>
                {r.text.slice(0, r.range[0])}
                <span className={`seg-${r.kind}`}>{r.text.slice(r.range[0], r.range[1])}</span>
                {r.text.slice(r.range[1])}
              </>
            ) : (
              r.text || " "
            )}
          </div>
        ))}
      </pre>
      <textarea
        className="json-input"
        value={value}
        onChange={(e) => onChange?.(e.target.value)}
        onScroll={sync}
        readOnly={readOnly}
        spellCheck={false}
        wrap="off"
        aria-label="Consumer JSON"
      />
    </div>
  );
}
