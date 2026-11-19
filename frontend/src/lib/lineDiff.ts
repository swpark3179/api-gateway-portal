/**
 * 줄 단위 비교 (JSON 탭의 변경 표시용).
 *
 * 앞뒤 공통 줄을 잘라낸 뒤 LCS 로 비교한다. Consumer JSON 은 길어야 수백 줄이라 O(n·m) 로 충분하다.
 * 바뀐 줄은 짝지어(삭제 i번째 ↔ 추가 i번째) 앞뒤 공통 글자를 뺀 가운데 부분을 "바뀐 글자"로 표시한다.
 */

export interface LineMark {
  /** 새 줄이 바뀌었거나 추가되었는가 */
  changed: boolean;
  /** 바뀐 글자 범위 [시작, 끝) — 줄 전체가 새로 생겼으면 null */
  range: [number, number] | null;
  /** 이 줄 바로 앞에서 옛 줄이 지워졌는가 */
  deletedBefore: boolean;
  /** 바뀌지 않은 줄이면 옛 텍스트의 줄 번호 (0부터) */
  from: number | null;
}

type Op = { t: "eq"; a: number; b: number } | { t: "del"; a: number } | { t: "ins"; b: number };

function ops(a: string[], b: string[]): Op[] {
  let start = 0;
  while (start < a.length && start < b.length && a[start] === b[start]) start++;
  let endA = a.length;
  let endB = b.length;
  while (endA > start && endB > start && a[endA - 1] === b[endB - 1]) {
    endA--;
    endB--;
  }
  const n = endA - start;
  const m = endB - start;
  // lcs[i][j] = a[start+i..], b[start+j..] 의 LCS 길이
  const lcs: Uint16Array[] = Array.from({ length: n + 1 }, () => new Uint16Array(m + 1));
  for (let i = n - 1; i >= 0; i--) {
    for (let j = m - 1; j >= 0; j--) {
      lcs[i][j] = a[start + i] === b[start + j] ? lcs[i + 1][j + 1] + 1 : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
    }
  }
  const out: Op[] = [];
  for (let k = 0; k < start; k++) out.push({ t: "eq", a: k, b: k });
  let i = 0;
  let j = 0;
  while (i < n || j < m) {
    if (i < n && j < m && a[start + i] === b[start + j]) {
      out.push({ t: "eq", a: start + i, b: start + j });
      i++;
      j++;
    } else if (j < m && (i >= n || lcs[i][j + 1] >= lcs[i + 1][j])) {
      out.push({ t: "ins", b: start + j });
      j++;
    } else {
      out.push({ t: "del", a: start + i });
      i++;
    }
  }
  for (let k = 0; k < a.length - endA; k++) out.push({ t: "eq", a: endA + k, b: endB + k });
  return out;
}

/** 두 줄에서 앞뒤 공통 글자를 뺀 가운데 범위 (새 줄 기준) */
function midRange(oldLine: string, newLine: string): [number, number] {
  let s = 0;
  while (s < oldLine.length && s < newLine.length && oldLine[s] === newLine[s]) s++;
  let eo = oldLine.length;
  let en = newLine.length;
  while (eo > s && en > s && oldLine[eo - 1] === newLine[en - 1]) {
    eo--;
    en--;
  }
  return [s, Math.max(s, en)];
}

/** 새 텍스트(b)의 줄마다 표시 정보. 마지막 줄 뒤에서 지워진 것은 `deletedAtEnd` */
export function markLines(oldText: string, newText: string): { marks: LineMark[]; deletedAtEnd: boolean } {
  const a = oldText.split("\n");
  const b = newText.split("\n");
  const marks: LineMark[] = b.map(() => ({ changed: false, range: null, deletedBefore: false, from: null }));
  const list = ops(a, b);
  let deletedAtEnd = false;
  let k = 0;
  while (k < list.length) {
    const op = list[k];
    if (op.t === "eq") {
      marks[op.b].from = op.a;
      k++;
      continue;
    }
    // 연속된 삭제/추가 덩어리
    const dels: number[] = [];
    const ins: number[] = [];
    while (k < list.length && list[k].t !== "eq") {
      const o = list[k] as Exclude<Op, { t: "eq" }>;
      if (o.t === "del") dels.push(o.a);
      else ins.push(o.b);
      k++;
    }
    ins.forEach((bi, idx) => {
      marks[bi].changed = true;
      marks[bi].range = idx < dels.length ? midRange(a[dels[idx]], b[bi]) : null;
    });
    if (dels.length > ins.length) {
      // 짝이 없는 삭제 — 덩어리 다음 줄(없으면 끝)에 표시
      const next = k < list.length ? (list[k] as { b: number }).b : undefined;
      if (next !== undefined) marks[next].deletedBefore = true;
      else deletedAtEnd = true;
    }
  }
  return { marks, deletedAtEnd };
}
