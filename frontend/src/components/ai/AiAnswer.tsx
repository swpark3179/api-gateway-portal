import { Markdown } from "../../lib/markdown";
import type { AiLookup } from "../../lib/types";
import { AiActionBlock } from "./AiActionCard";

/**
 * AI 답변 — 답변 스타일 템플릿(lib/markdown + styles/ai-answer.css) 으로 그린다. AI 창과 AI FAQ 가 같이 쓴다.
 *
 * @param live      true 면 수정 · 등록 제안을 실행할 수 있는 카드로, false(FAQ) 면 요약만
 * @param streaming 답변이 흘러나오는 중 (제안 카드는 끝난 뒤에 연다)
 */
export default function AiAnswer({ text, live = false, streaming = false, lookups = {} }: {
  text: string;
  live?: boolean;
  streaming?: boolean;
  lookups?: Record<string, AiLookup>;
}) {
  return (
    <Markdown
      text={text}
      renderAction={(body, complete) => (
        <AiActionBlock body={body} complete={complete} streaming={streaming} lookups={lookups} live={live} />
      )}
    />
  );
}
