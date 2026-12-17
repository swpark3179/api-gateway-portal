# API Gateway 포털

중공업 IT파트 3세대 API(Apache APISIX)를 관리하는 웹 포털입니다.
내 PC에서만 쓰던 `api-gateway-manager`(Tauri 데스크톱 앱)의 기능을 여러 사람이 쓰도록 옮기면서, 사용자별 권한을 나눕니다.

## 기능

| 기능 | 대상 |
|---|---|
| Knox SSO 로그인 (다른 로그인 수단 없음) — **사용자 목록에 등록된 사람만** | 등록된 사용자 · 설정 관리자 |
| 개발/운영 게이트웨이 Consumer 목록 조회 (인증 정보 제외) | 로그인한 전체 사용자 |
| 개발/운영 게이트웨이 Route 목록 조회 (플러그인 원본 제외, Service 별 필터) | 로그인한 전체 사용자 |
| Route 상세 (폼 편집 · 원본 JSON) / 등록 / 수정 / 삭제 — 개발 서버 새 Route 는 권한그룹 `shiitpart` 기본 포함 | Route 상세조회 / 등록 / 수정 / 삭제 권한 |
| 새 Route with Spec — Service → 스펙(파일 · spec_url) → 경로 접두사 순으로 Route 와 비교 → 등록·수정 | 새 Route with Spec 권한 (+ 등록은 Route 등록, 수정은 Route 수정) 또는 '신규 등록' 권한 (미등록 API 만 등록) |
| AI (Samsung FabriX) — 등록 정보를 보고 답하기 · 상황별 안내 · 상세 조회 · 수정/등록 제안 → 확인 후 저장 (삭제 없음) | 로그인한 전체 사용자 (조회 · 저장은 그때마다 그 기능의 권한 확인) |
| AI FAQ — 마음에 든 AI 대화를 FAQ 로 등록 (질문자 정보 가림) · FAQ 화면 | 등록 · 조회는 누구나, 수정 · 삭제는 관리자 |
| Service · Upstream 목록 조회, Upstream 헬스 상태 조회 (Control API) | 로그인한 전체 사용자 |
| Service · Upstream 상세 (폼 편집 · 원본 JSON · 사용처) / 등록·수정 / 삭제 | 각 상세조회 / 등록·수정 / 삭제 권한 |
| Consumer 상세 (폼 편집 · 게이트웨이 원본 JSON · JWT 토큰 조회) | 상세조회 권한 |
| Consumer 등록 · 수정 | 등록·수정 권한 |
| Consumer 삭제 | 삭제 권한 |
| 토큰 재발급 (jwt-auth secret 교체 → 기존 토큰 무효) | 토큰 재발급 권한 |
| 운영서버 토큰 생성 — 개발 Consumer 를 같은 정보로 운영에 등록, secret(jwt-auth · 개인 식별)만 새로 | 개발 상세조회 + 운영 등록·수정 권한 |
| llm-wiki — 원문을 AI 가 읽어 지식 페이지로 쌓고(제안 → 검토 → 저장), 직접 편집 · 점검 · 기록. AI 답변이 관련 페이지를 참고 | 관리자 (AI 참고는 모든 질문에 자동) |
| 내 권한 확인 | 로그인한 전체 사용자 |
| 사용자 등록·삭제, 역할그룹 생성·멤버 지정, 권한 부여 (기능 × 개발/운영) | 관리자 |
| DB 백업 (지금 백업 · 매일 자동 · 업그레이드 직전 자동, 목록 · 받기 · 삭제) / 복원은 서버의 `restore.sh` | 관리자 |
| 변경 이력 (권한 변경 + Consumer 변경) | 관리자 |

- 관리자는 **설정 `portal.admins`에 적은 사람**만 될 수 있습니다. 항목마다 EPID(권장) 또는 Knox ID를 적습니다 (대소문자 무시). 관리자는 모든 권한을 가집니다.
- **사용자 등록 기준은 EPID** (Knox 사용자 고유 ID, `EP_USERID`)입니다.
  - 메일 주소는 @ 뒤 도메인이 다른 사람이 있어서 기준으로 쓰지 않습니다.
  - 관리자가 EPID(+ 선택으로 표시용 이름)로 등록하면, 첫 로그인 때 Knox ID·이름·부서가 채워집니다.
  - EPID 도입 전에 Knox ID로 등록된 사용자는 다음 로그인 때 EPID가 자동으로 채워집니다 (V3 마이그레이션). 이미 EPID가 있는 행은 Knox ID가 같아도 다른 사람으로 봅니다.
- **로그인 제한** (`portal.require-registration: true`, 기본값)
  - 관리자 > 사용자 화면에 등록된 사람만 로그인할 수 있습니다. 목록에 없으면 로그인 화면에 "포털 사용자로 등록되지 않은 계정입니다"와 그 사람의 **EPID**·Knox ID를 보여 줍니다 (관리자에게 그대로 전달하면 됩니다).
  - 설정 관리자는 목록에 없어도 로그인할 수 있습니다 (처음 사용자를 등록할 사람이 필요합니다).
  - 사용자를 삭제하면 다음 로그인부터 막힙니다. 이미 로그인한 세션은 만료(30분)까지 유지됩니다.
  - mock 프로필은 시연용으로 `false`입니다.
- 권한은 개발/운영 서버별로 따로 줍니다. 개발에서 상세조회 권한이 있어도 운영에서는 목록만 보입니다.
- 기존 Consumer를 수정·삭제·재발급하려면 상세 화면에 들어가야 하므로 **상세조회 권한도 함께** 줘야 합니다.

### Consumer 목록 · 상세 화면

- 목록 열: desc(최소 360px 보장, 좁으면 가로 스크롤), username, 권한그룹, 개인식별(Y/N), 수정일시

- **폼 편집**
  - username, desc, jwt-auth(key · secret · exp), 권한그룹, 담당자, 개인 식별기능을 편집합니다.
  - 바꾼 칸에는 '변경'이 표시됩니다.
- **JSON**
  - 게이트웨이에서 조회한 원본 JSON을 그대로 보여 줍니다.
  - 폼 편집에서 바꾼 내용이 바로 반영되고, 바뀐 부분은 **보라색**으로 칠해집니다.
  - JSON 탭에서 직접 바꾼 부분은 **주황색**, 지워진 줄 자리는 선으로 표시됩니다.
  - JSON에서 직접 바꾼 내용이 있으면 저장(또는 'JSON 변경 되돌리기')하기 전에는 폼 편집으로 갈 수 없습니다.
  - 저장할 때 JSON 형식과 필수 키를 검사합니다. 필수 키: `desc`, `id`, `username`, `plugins.jwt-auth`와 그 안의 `exp`, `key`, `secret`.
  - `id`·`create_time`·`update_time`은 게이트웨이가 관리하므로 저장 요청에서 뺍니다 (기존 매니저와 같음).
- **접근 가능 Route**
  - 이 Consumer의 권한그룹과 Route의 허용 그룹(shi-auth)이 겹치는 Route 목록입니다.
  - 권한 검사가 없는 Route(전체 허용)와 내부용 Route는 넣지 않습니다.
  - 'Route 목록에서 보기'는 Route 목록을 같은 조건(`?consumer=`)으로 엽니다.
- **JWT 토큰**
  - 저장된 key·secret으로 서명한 HS256 토큰입니다. nbf(2025-08-01)와 exp(3000-12-31)는 고정값입니다.
  - **토큰 재발급**은 secret을 새로 만들어 저장하므로, 지금 쓰는 토큰은 바로 쓸 수 없게 됩니다.
- **동시 수정 보호**: 화면을 연 뒤 다른 곳에서 같은 Consumer가 바뀌었으면 저장을 막습니다(409). 새로고침한 뒤 다시 하면 됩니다.

### Route 화면

- **목록** (누구나)
  - 열: name(+desc, 320px 고정), uri, methods, 권한그룹, status, 수정일시
  - 권한그룹 열은 세 가지 상태를 구별합니다.
    - 허용 그룹 배지
    - **전체 허용**: `shi-auth` 없음 → 그룹 제한 없이 호출 가능
    - **허용 그룹 없음**: `shi-auth`는 있지만 그룹이 빔 → 어떤 Consumer도 호출 불가
  - 필터
    - 검색, status(전체·활성·비활성)
    - **Service**: 연결된 service_id로 거르기. 주소 `?service=<id>`로도 지정되며, Service 목록의 Route 수를 누르면 이 상태로 열립니다.
    - **Consumer**: 그 Consumer가 권한그룹으로 호출할 수 있는 Route (`?consumer=<username>`). Consumer 상세의 '접근 가능 Route'와 같은 결과입니다.
  - name이 `internal-`로 시작하는 내부용 Route는 기본으로 숨깁니다 ('내부용 포함').
- **상세**: 폼 편집과 원본 JSON 탭이 있습니다. 동작은 Consumer와 같습니다 (변경 색 표시, JSON 직접 수정 시 폼 이동 차단).
  - 폼 항목
    - name, desc, status, uri(콤마로 여러 개 → `uris`), methods(하나도 고르지 않으면 전체)
    - service_id(요청이 가는 Upstream도 표시)
    - proxy-rewrite: 없음 / uri / 정규식 첫 쌍
    - 권한: 권한그룹 지정 / **전체 허용**. 전체 허용을 고르면 `shi-auth`를 지웁니다.
    - 개인식별
  - proxy-rewrite의 headers·host, 정규식의 둘째 이후 쌍처럼 폼에 없는 설정은 그대로 둡니다.

### 새 Route with Spec (Route 목록 → '새 Route with Spec')

기존 매니저의 API 스펙 Import 와 같은 규칙입니다. 화면은 진행 순서대로 ① Service → ② 스펙 → ③ 경로 접두사 카드이고, 결과는 '미등록' 카드가 기본입니다.

0. **Service 선택**: 먼저 고릅니다. 바꾸면 불러온 스펙을 지웁니다.
1. **스펙 불러오기**: OpenAPI 3.x YAML/JSON 파일을 올리거나(8 MiB 까지), 선택한 Service 의 `labels.spec_url` 에서 받습니다.
   - Swagger 2.0 은 거절합니다. 스키마 검증은 하지 않으므로 3.1 문서나 조금 틀린 문서도 읽힙니다. `$ref` 로 다른 파일을 가리키는 경로는 건너뛰고 알려 줍니다.
   - spec_url 은 서버가 받아 옵니다 (http/https, 프록시 없음, 인증 헤더 없음).
2. **경로 접두사**: Service 의 `labels.path_prefix`(Service 상세에서 입력)가 기본값이고, 없으면 스펙 `servers[0].url` 의 경로입니다. 고치면 다시 비교합니다.
   - 'Route 등록' 권한이 없어도 '새 Route with Spec 신규 등록' 권한이 있으면 미등록 행에서만 새 Route 를 저장할 수 있습니다 (`POST /oas/routes` — 이미 등록된 경로 × 메서드면 409).
3. **결과**: API(경로 × 메서드)마다 `일치` / `속성 차이` / `미등록`.
   - 선택한 Service 에 묶인 Route(service_id)하고만 비교합니다. 경로는 대소문자를 구분하고, 경로가 같아도 메서드가 다르면 미등록입니다. methods 가 없는 Route 는 모든 메서드를 받습니다.
   - 끝이 `*` 인 Route 는 접두 일치로 걸리며, 정확히 같은 경로가 우선입니다 ('와일드카드 일치' 표시).
   - 비교 항목: name · uri · proxy-rewrite · desc. methods · status · 권한그룹은 비교하지 않습니다.

| 스펙 | Route 값 |
|---|---|
| uri | 접두사 + 경로. 끝 파라미터 → `*`, 중간 파라미터 → `:name` |
| proxy-rewrite | 파라미터가 없으면 `uri` = 스펙 경로, 있으면 `regex_uri` = [`^접두사+경로`, 접두사를 뺀 경로 + `$n`] |
| name | Service 의 `labels.name_prefix` (없으면 접두사를 대문자 + `/`) + 경로(끝 파라미터 제외), 100자 |
| desc | summary (없으면 description), 255자 |

- **미등록** 행 → 새 Route 화면이 스펙 값(methods 는 그 메서드 하나, 권한그룹 비어 있음)으로 채워져 열립니다. 등록하면 비교 화면으로 돌아옵니다.
  권한그룹을 비워 두면 어떤 Consumer 도 호출할 수 없으니 등록 전에 넣으세요.
- **속성 차이** 행 → 다른 항목을 골라(기본은 모두 선택) 저장합니다. 고른 항목만 바꾸고 나머지 설정·플러그인은 그대로 둡니다. 저장할 요청 본문이 색으로 표시됩니다.
- **일치** 행 → Route 상세로 갑니다.
- 한 번에 일괄 반영하는 기능은 없습니다 (한 건씩 확인하고 저장).
- 불러온 스펙과 조건은 브라우저 탭을 닫기 전까지 남습니다.

### AI (오른쪽 아래 'AI' 버튼)

Samsung FabriX Chat API 로 답합니다 (`Desktop\FabrixSample2` 와 같은 호출 방식, 스트리밍). 모델은 기본(gpt-oss-120b) / 고급(GLM 5.2).

**참고하는 정보** — 질문할 때마다 시스템 프롬프트에 넣습니다.
- 포털 · APISIX 규약 (권한그룹 · shi-auth · proxy-rewrite · 화면 메뉴)
- **내 권한** (서버별 기능 이름, 관리자면 '모든 기능')
- **현재 등록 정보**: 개발 · 운영의 Consumer · Route · Service · Upstream 목록 요약. 창 위의 '기준 서버'를 먼저 적습니다.
  - 목록 화면과 같은 값만 씁니다 (비밀값 없음, Consumer 담당자 이름 제외).
  - `portal.ai.max-inventory-chars`(기본 40000자)를 넘으면 나머지는 건수만 적습니다.
- 상세 화면에서는 '현재 화면 첨부'로 그 리소스 원본을 붙입니다. 상세조회 권한이 없으면 첨부하지 않고 안내만 합니다.

**하고 싶은 일을 말하면** (예: "ERP 시스템에서 인사 API 를 호출하고 싶어") 관련 Consumer · Route 를 실제 이름으로 짚고, 단계별로 할 일과 단계마다 필요한 권한(:ok 있음 / :warn 필요)을 안내합니다.

**포털 액션** — FabriX 에는 tool calling 이 없어서, AI 가 답변 안에 ` ```portal-action ` JSON 블록을 쓰고 포털이 처리합니다.

| 액션 | 처리 | 권한 확인 |
|---|---|---|
| `view` 조회 | 포털이 바로 읽어 결과를 AI 에게 돌려주고, AI 가 이어서 답합니다. 창에는 조회 칩(조회함 · 권한 없음 · 없음)이 보입니다. 답변 하나에 최대 2라운드 · 라운드당 5개 | 조회할 때 상세조회 권한 |
| `update` 수정 · `create` 등록 | **제안 카드**: 바뀌는 항목과 변경 내용(diff)을 보고 '저장'. 운영 서버는 확인 창을 한 번 더 띄웁니다. 자동 저장은 없습니다. | 미리보기 때 한 번, **저장 직전에 한 번 더** (수정 = 상세조회 + 등록·수정, 등록 = 등록·수정) |

- 권한이 없으면 오류 대신 "'개발 Route 등록·수정' 권한이 없어 … 포털 관리자에게 요청하세요"처럼 필요한 권한을 알려 줍니다.
- 저장할 때는 화면이 보낸 결과물이 아니라 **최신 원본을 다시 읽어** 제안을 적용합니다. 미리보기 뒤 누가 바꿨으면 409로 막습니다. 저장은 기존 서비스로 하므로 같은 검증 · 변경 이력(*_UPDATE / *_CREATE)이 남고, `AI_ACTION` 이력이 하나 더 남습니다.
- 비밀값(`***` 또는 secret · key · token · Authorization 처럼 생긴 키)은 AI 로 바꿀 수 없습니다. Consumer 등록의 secret 은 서버가 만듭니다 (AI 가 쓴 값은 버림).
- **삭제는 AI 로 하지 않습니다.**
  - 질문에 삭제 API 호출이 있으면 AI 를 부르지 않고 차단합니다.
  - 답변에 나오면 그 자리에서 끊고 "차단됨" 안내로 바꿉니다. 그 답변은 대화 기록 · FAQ 에서 뺍니다.
  - 차단 대상: `DELETE /apisix/admin/routes/…`, 리소스 경로 근처의 `curl -X DELETE`, `method: 'delete'`, `requests.delete(…routes…)`, `"action":"delete"`. 리소스는 routes · consumers · services · upstreams, 포털 API `/api/gateways/{env}/…` 포함.
  - "삭제 권한" 같은 문장이나 "methods 에 DELETE 추가" 같은 설명은 막지 않습니다.

**답변 스타일 템플릿** (`lib/markdown.tsx` + `styles/ai-answer.css`, AI 창과 FAQ 가 같이 씀) — 시스템 프롬프트의 '답변 양식'으로 모델에게 알려 줍니다.

| 문법 | 모양 |
|---|---|
| 첫 문단 결론, `###` / `####` 제목 | 16px 굵게 / 14px 보라 막대 |
| 표 `\| … \|` | 머리줄 · 줄무늬 · 가로 스크롤 |
| ` ```json ` · ` ```yaml ` · ` ```bash ` | 어두운 코드 상자, 언어 이름 · 복사 버튼, 키 · 문자열 · 숫자 · 불리언 색 |
| `> [!NOTE]` · `[!TIP]` · `[!WARNING]` · `[!CAUTION]` | 파랑 · 초록 · 노랑 · 빨강 강조 상자 |
| `:ok[정상]` `:warn[주의]` `:err[위험]` `:info[참고]` `:dev[개발]` `:prod[운영]` | 색 배지 |
| `==강조==` · `-# 보충` · `- [ ]` / `- [x]` · `` `코드` `` · `---` | 형광 · 작은 회색 글씨 · 점검표 · 인라인 코드 · 구분선 |

**AI FAQ** (메뉴 'AI FAQ')
- 답변 아래 'FAQ 로 등록': 제목(기본은 질문 첫 줄) · 분류 · '앞 대화도 포함'.
- **포털이 직접 받은 답변만 등록됩니다.** 화면이 보낸 글은 쓰지 않습니다. 답변마다 서버가 `messageId` 를 주고, 등록할 때 서버에 보관한 그 답변을 씁니다. 본인 답변만, 12시간 안에, 서버를 다시 띄우면 비워집니다.
- **질문자 정보를 가립니다.**
  - 등록자의 이름 · Knox ID · EPID · 사번 · 메일 → `[질문자]`
  - 메일 · 전화번호 · 주민번호 형식 · EPID 형식 → `[메일]` · `[전화번호]` · `[개인정보]` · `[EPID]`
  - FAQ 데이터에는 작성자를 저장하지 않고, 관리자만 보는 변경 이력(FAQ_CREATE)에만 등록자가 남습니다.
- FAQ 화면: 검색 · 분류 칩 · 카드 목록 · 대화 보기(같은 답변 양식) · 'AI 에게 다시 묻기'. 관리자는 제목 · 분류를 수정하고 삭제할 수 있습니다.
- FAQ 안의 수정 · 등록 제안은 실행하지 않고 요약만 보여 줍니다.

**그 밖**
- 한 사용자가 동시에 여러 답변을 받을 수 없습니다. 답변 한 라운드의 제한 시간은 180초입니다.
- '크게 보기'로 창을 760px 로 넓힐 수 있습니다.
- `portal.ai.endpoint-url` · `client-key` · `openapi-token` 이 모두 있어야 버튼이 보입니다. mock 프로필은 FabriX 를 부르지 않는 가짜 답변을 씁니다.
  - mock 시나리오 (질문에 이 말이 있으면): '조회' → 조회 칩, '권한그룹 추가' → 수정 제안, '등록' → 등록 제안, '삭제 API' → 차단, 그 밖 → 답변 양식 견본
- FabriX 는 사내 프록시를 거치면 응답이 오지 않아서, 포털은 항상 직접 연결합니다.
- **실제 FabriX 로는 아직 검증하지 못했습니다** (이 PC 에는 키가 없음). 모델이 `portal-action` 블록을 잘 쓰는지 사용자 환경에서 확인하고, 필요하면 `ai/AiService.java` 의 `SYSTEM_PROMPT` 를 다듬습니다.

### Service · Upstream 화면

- **목록** (누구나)
  - Upstream: id, name, nodes(디스커버리면 `dns · 서비스명`), 헬스체크, 수정일시. timeout · type · 사용처는 상세에서 봅니다.
    - '헬스 상태 조회'를 누르면 Control API(`/v1/healthcheck`)에서 노드 상태를 읽어 `정상 2/2`·`일부 이상 1/2`처럼 보여 줍니다.
  - Service: id, name, name 접두어, log-key, Route 수(누르면 그 Service의 Route 목록), 수정일시. upstream · 플러그인은 상세에서 봅니다.
- **상세**는 Consumer와 같은 방식입니다.
  - 폼 편집과 원본 JSON 탭이 있고, 바뀐 부분이 색으로 표시됩니다. JSON에서 직접 바꾼 내용이 있으면 폼 탭으로 갈 수 없습니다.
  - Upstream 폼: name, desc, type, scheme, 노드(host·port·weight), timeout. 헬스체크(checks)·tls 등은 JSON 탭에서 편집합니다.
  - Service 폼: name, desc, upstream_id(목록에서 선택), labels의 spec_url·name_prefix, jwt-auth·개인식별 on/off, shi-log의 log-key
  - 추가 탭: Upstream은 '헬스 상태'(노드별 상태·카운터)와 '사용처', Service는 'Route'(이 Service를 쓰는 Route)
- **등록**
  - id를 비우면 게이트웨이가 정하고(`POST`), 적으면 그 id로 만듭니다(`PUT /{id}`). 이미 있는 id는 막습니다.
- **삭제**
  - 다른 리소스가 쓰고 있으면 게이트웨이가 거절하며, 그 사유를 화면에 그대로 보여 줍니다.

## 구성

```
src/main/java/com/shi/apigw/portal/
  sso/       Knox SSO 복호화 (sso-login에서 가져옴), mock/ = 가짜 Knox Agent
  auth/      Spring Security(세션 + CSRF 쿠키), 로그인 API, 설정 관리자
  gateway/   APISIX Admin API 호출, Consumer 목록·상세·저장·삭제·토큰, 검증
  oas/       새 Route with Spec (OpenAPI 읽기, 경로 → Route 변환 규칙, Route 비교, spec_url 받기, 신규 등록 전용 API)
  wiki/      llm-wiki (페이지 · 원문 · 기록, BM25 검색, AI 수집 제안, 점검, AI 답변 참고)
  ai/        AI (FabriX Chat API 클라이언트, mock, SSE, 등록 정보 · 조회 루프 · 제안 미리보기/저장 · 삭제 차단)
  faq/       AI FAQ (등록 · 가림 · 목록 · 관리자 수정/삭제)
  access/    사용자·역할그룹·권한·변경 이력 (JPA + Flyway)
  web/       오류 응답, SPA 경로 forward
src/main/resources/
  application.yml          기본 설정
  application-mock.yml     키 없이 시연 (가짜 Knox Agent + 메모리 게이트웨이)
  application-server.yml   컨테이너(Jib) 배포용
  db/migration/            Flyway
frontend/                  React 19 + Vite + TypeScript. OPUS-X 디자인 CSS는 매니저에서 가져옴
config/                    application-local.yml.example (실제 local.yml은 git 제외)
deploy/                    Docker swarm 배포: docker-compose.yml, start.sh, kill.sh, .env.example, config/application-server.yml.example
gradle-local.ps1           PC에 설치된 Gradle 로 태스크 실행 (Gradle wrapper 는 두지 않음)
run-local.ps1              로컬 실행 (gradle bootRun)
```

- 스택: Java 21, Spring Boot 3.5, H2 파일 DB, React 19
- Gradle이 `frontend`를 빌드해 jar(·이미지)의 `static/`에 넣습니다.

## Gradle

Gradle wrapper(`gradlew`)는 두지 않습니다. PC에 설치된 Gradle 9.x를 씁니다.

`gradle-local.ps1`이 다음 순서로 찾아서 실행합니다.

| 대상 | 찾는 순서 |
|---|---|
| Gradle | `GRADLE_HOME` → PATH의 `gradle` → `C:\tools\gradle-9.7.1` |
| JDK 21 | `JAVA_HOME` → `C:\tools\jdk21` |
| Gradle 홈 | `GRADLE_USER_HOME` → `C:\tools\gradle-home-shiapi` (사내 프록시·인증서 설정 포함) |

```powershell
.\gradle-local.ps1 test -PskipFrontend
.\gradle-local.ps1 build
```

PATH에 gradle이 있고 환경변수가 잡혀 있으면 `gradle bootRun`, `gradle jib`처럼 바로 써도 됩니다.

## 로컬 실행 (bootRun)

### 키 없이 둘러보기 (mock)

```powershell
.\run-local.ps1 -Profile mock
# http://localhost:8080
```

- 가짜 Knox Agent와 메모리 게이트웨이(fixture로 시작)를 씁니다.
- 메모리 DB라서 재기동하면 사용자·권한·Consumer 변경이 초기화됩니다.
- 기본 사용자는 `mock.user`(관리자)입니다.
- 일반 사용자로 보려면:
  `.\gradle-local.ps1 bootRun --args="--spring.profiles.active=mock --knox.sso.mock.user-info.EP_LOGINID=kim.user"`

### 게이트웨이 접속 주소

**APISIX 를 부르는 것은 포털 서버(백엔드)입니다.** 브라우저(사용자 PC)는 포털의 `/api/**` 만 부르고 APISIX 에 직접 접속하지 않습니다.
그래서 사용자 PC → APISIX Admin API 방화벽은 필요 없고, 사용자는 포털 주소(`PORTAL_PORT`)에만 접속하면 됩니다.

```
사용자 PC ──(포털 :8080)──▶ 포털 컨테이너 ──(컨테이너명:포트, Docker 네트워크 안)──▶ APISIX Admin / Control API
```

`application.yml` 의 `portal.gateway.envs.<dev|prod>` 에 **포털 서버가 부르는 주소**를 호스트 + 포트로 적습니다. 기본값은 서버(Docker)용 컨테이너 주소입니다.

| 키 | 설명 | 기본값 (개발 / 운영) |
|---|---|---|
| `host` | APISIX 컨테이너명 · swarm 서비스명 (포털과 같은 Docker 네트워크) | `api-gateway-dev` / `api-gateway-prod` (`APISIX_DEV_HOST` · `APISIX_PROD_HOST`) |
| `admin-port` | 컨테이너 **안쪽** Admin API 포트 → `http://{host}:{admin-port}/apisix/admin` | 9080 (`APISIX_*_ADMIN_PORT`). APISIX 3.x 기본은 9180 이니 `admin_listen` 에 맞춘다 |
| `control-port` | Control API 포트 → `/v1/healthcheck` (비우면 헬스 상태 조회 안 함) | 9090 (`APISIX_*_CONTROL_PORT`) |
| `scheme` | http / https | http (`APISIX_*_SCHEME`) |
| `base-url`, `control-url` | 호스트 · 포트로 표현할 수 없을 때 주소 전체 (지정하면 우선) | — |
| `admin-key` | Admin API 키 (`X-API-KEY`) | 환경변수 · 마운트한 설정 파일 |

- **실제 값은 서버의 `${PORTAL_HOME}/config/application-server.yml`** (`deploy/config/application-server.yml.example`) 이나 환경변수로 넣습니다.
  확인: `docker exec <포털 컨테이너> getent hosts api-gateway-dev`. 기동 로그에 `게이트웨이 [dev] 포털 서버 → http://…/apisix/admin` 으로 실제로 부르는 주소가 찍힙니다.
- **운영 APISIX 가 다른 서버에 있어 같은 Docker 네트워크가 아니면** 컨테이너명으로 닿지 않습니다. 그때는 `host` 에 운영 서버 IP, `admin-port` 에 그 서버가 공개한 포트를 적습니다.
  이 경우에도 필요한 것은 **포털 서버 → 운영 서버** 방화벽과 운영 APISIX 의 `allow_admin` 이고, 사용자 PC 방화벽은 필요 없습니다.
- APISIX 쪽: `deployment.admin.allow_admin` 에 포털 컨테이너의 네트워크 대역, Control API 는 `apisix.control.ip: 0.0.0.0` (기본은 127.0.0.1 에만 열림).
- **포털을 PC 에서 띄워 개발할 때만** 그 PC 가 포털 서버가 되므로 PC 에서 닿는 외부 주소(개발 `60.101.107.90:9080`, 운영 `60.101.207.91:7096`)를 `config/application-local.yml` 에 적습니다 (`config/application-local.yml.example` 에 들어 있음). 그 PC → APISIX 방화벽이 필요하며, 서버 배포 · 일반 사용자와는 무관합니다.

### 실제 환경 (local)

1. `config\application-local.yml.example`을 `config\application-local.yml`로 복사합니다.
2. 다음 값을 채웁니다.
   - Knox 개인키
   - 개발·운영 Admin 키
   - `portal.admins` (EPID 권장)
   - AI: `portal.ai.endpoint-url` · `client-key` · `openapi-token` (FabrixSample2 의 `.env` 값)
3. `.\run-local.ps1`

환경변수로도 넣을 수 있습니다: `KNOX_SSO_PRIVATE_KEY`, `APISIX_ADMIN_KEY_DEV`, `APISIX_ADMIN_KEY_PROD`, `FABRIX_ENDPOINT_URL`, `FABRIX_CLIENT_KEY`, `FABRIX_OPENAPI_TOKEN`

### 화면 개발

```powershell
.\run-local.ps1 -Profile mock -SkipFrontend   # 백엔드 8080
cd frontend; npm run dev                      # 화면 5173 (/api, /mock-knox-agent 는 8080으로 프록시)
```

### 화면 모션

`frontend/src/styles/motion.css` 에 모아 두었습니다. 디자인 토큰(`--duration-*`, `--ease-*`)을 쓰고, 0.32초를 넘지 않습니다.

| 대상 | 동작 |
|---|---|
| 화면 전환 | 새 화면이 6px 아래에서 떠오르며 나타남 |
| 탭 | 밑줄이 가운데서 펼쳐짐 |
| 표 | 행이 차례로 나타남 (앞 10행만 시차), 누를 수 있는 행은 hover 때 보라색 틴트 |
| 상세 패널 (사용자 · 역할그룹) | 오른쪽에서 밀려 들어옴 |
| 알림 띠 · 토스트 | 나타날 때 · 사라질 때 페이드. 토스트는 화면 아래 가운데 (AI 버튼과 겹치지 않게) |
| AI | 버튼·창이 오른쪽 아래에서 열리고 닫힘, 답변 대기 중 점 3개, 답변이 흐르는 동안 끝에 커서 |
| 그 밖 | 버튼 누름, 저장 안 한 변경 점의 맥박, 불러오는 중 표시는 0.15초 뒤에 (빠른 요청에서 깜빡임 방지) |

- **Windows '애니메이션 효과'가 꺼져 있으면** (설정 > 접근성 > 시각 효과, 사내 PC 에 흔함) 브라우저가 '동작 줄이기'로 알려 줍니다.
  이때는 이동·확대·시차·맥박을 빼고 짧은 페이드와 색 전환만 남깁니다.

## 서버 배포 (Jib)

Jib는 Docker 데몬 없이 컨테이너 이미지를 만듭니다.
- 베이스 이미지: `eclipse-temurin:21-jre`
- 이미지 태그: `0.1.0`, `latest`

```powershell
# 레지스트리로 push
$env:REGISTRY_USERNAME = '...'; $env:REGISTRY_PASSWORD = '...'      # 필요할 때만
.\gradle-local.ps1 jib -Pimage=<레지스트리>/<경로>/api-gateway-portal

# 레지스트리 없이 tar 로 만들어 서버에서 load
.\gradle-local.ps1 jibBuildTar        # → build\jib-image.tar
#   서버: docker load -i jib-image.tar

# 이 PC 에 Docker 가 있으면
.\gradle-local.ps1 jibDockerBuild
```

| 옵션 | 설명 |
|---|---|
| `-Pimage=` | 이미지 이름. 환경변수 `PORTAL_IMAGE`로도 지정 가능. 기본값 `api-gateway-portal` |
| `-PbaseImage=` | 베이스 이미지. 사내 미러를 쓸 때 바꿉니다 |
| `-PallowInsecure=true` | HTTP 레지스트리 허용 |

이미지 구성:
- 작업 디렉터리 `/app`, 포트 8080
- 프로필 `server` (`application-server.yml`)
- DB는 `/app/data` 에 생깁니다. 볼륨으로 마운트해야 재배포해도 사용자·권한이 남습니다.

**비밀 정보는 이미지에 들어가지 않습니다.** 서버의 설정 파일(마운트)이나 환경변수로 넣습니다.

### Docker swarm 서버에서 기동 · 중지 (`deploy/`)

서버에는 `deploy/` 폴더의 파일만 있으면 됩니다.

| 파일 | 내용 |
|---|---|
| `docker-compose.yml` | 포털 서비스 정의 (`docker stack deploy` 용) |
| `start.sh` | 기동 · 재배포. `.env` 를 읽고 swarm 모드 · 설정 파일 · 네트워크를 확인한 뒤 `docker stack deploy` |
| `kill.sh` | 중지. `docker stack rm` 후 컨테이너가 내려갈 때까지 기다린다 (data · 설정 파일은 남는다) |
| `restore.sh` | DB 를 백업으로 복원. 인자 없이 실행하면 백업 목록 (아래 'DB 백업 · 복원') |
| `.env.example` | 배포 변수 (스택 이름, 이미지, 노드, 포털 폴더, 포트, APISIX 네트워크) |
| `config/application-server.yml.example` | 비밀 설정 템플릿 (Knox 개인키, Admin 키, 관리자, APISIX 주소, FabriX 키) |

처음 한 번:

```bash
# 1) 개발 PC: 이미지 올리기
.\gradle-local.ps1 jib -Pimage=<레지스트리>/<경로>/api-gateway-portal

# 2) 서버: deploy/ 를 복사하고 변수·설정을 채운다
cd deploy
cp .env.example .env                       # PORTAL_IMAGE · PORTAL_NODE · PORTAL_HOME · APISIX_NETWORK …
mkdir -p /opt/api-gateway-portal/config    # PORTAL_HOME
cp config/application-server.yml.example /opt/api-gateway-portal/config/application-server.yml
chmod 600 /opt/api-gateway-portal/config/application-server.yml   # PASTE_… 값을 채운다
chmod +x start.sh kill.sh
docker login <레지스트리>                   # 사설 레지스트리면

# 3) 기동
./start.sh            # .env 의 PORTAL_TAG (기본 latest)
./start.sh 0.1.0      # 태그 지정
```

새 버전 배포는 이미지를 올린 뒤 `./start.sh` (또는 `./start.sh <태그>`)를 다시 실행합니다. 중지는 `./kill.sh`, 로그는 `docker service logs -f apigw-portal_portal`.

- **replicas 1, 한 노드에 고정** (`PORTAL_NODE`): H2 파일 DB(`${PORTAL_HOME}/data`)를 두 컨테이너가 열 수 없습니다. 재배포도 stop-first 라 잠깐 끊깁니다.
- **포트는 host 모드**: swarm ingress(라우팅 메시)를 거치면 클라이언트 IP 가 바뀌어 Knox 의 `verify-client-ip` 가 실패합니다. 사용자는 `PORTAL_NODE` 노드의 `PORTAL_PORT` 로 접속합니다.
- **APISIX 네트워크** (`APISIX_NETWORK`): APISIX 가 붙어 있는 overlay 네트워크여야 합니다. APISIX 가 일반 컨테이너면 `--attachable` overlay 네트워크에 붙여야 swarm 서비스가 같은 네트워크에 들어갈 수 있습니다. start.sh 가 overlay 인지 확인합니다.
- 설정 파일의 `portal.gateway.envs.*.host` 에는 그 네트워크에서 보이는 APISIX 이름(swarm 서비스 이름 또는 컨테이너명)을 적습니다.
- 줄바꿈: `start.sh` · `kill.sh` 는 LF 여야 합니다 (`.gitattributes` 로 고정). Windows 에서 고쳐 복사했다면 `sed -i 's/\r$//' *.sh`.

### DB 보존 (중지 · 재기동해도 남는가)

DB 는 H2 파일 `${PORTAL_HOME}/data/portal.mv.db` 입니다 (컨테이너 안 `/app/data`, 호스트 폴더를 마운트). 사용자 · 역할그룹 · 권한 · 변경 이력 · AI FAQ 가 여기에 있습니다.

| 상황 | DB |
|---|---|
| `./kill.sh` → `./start.sh`, 새 이미지로 `./start.sh <태그>`, 컨테이너 재시작 · 노드 재부팅 | **남음** (호스트 폴더) |
| 저장 직후 강제 종료 (`stop_grace_period` 초과 · OOM · 정전 · `docker kill`) | **남음** — `WRITE_DELAY=0` 으로 커밋을 바로 디스크에 쓴다 |
| `${PORTAL_HOME}/data` 를 지움, `PORTAL_HOME` · `PORTAL_NODE` 를 바꿈 | 빈 DB 로 시작 (다른 폴더 · 다른 노드를 보므로) |
| `-v` 없이 `docker run` | 이미지의 VOLUME 이 익명 볼륨으로 생겨, 컨테이너를 새로 만들면 빈 DB |

- **확인한 내용:**
  - H2 기본값은 커밋을 500ms 모아 씁니다. 예전 설정(`AUTO_SERVER=FALSE` 만)으로 저장 직후 프로세스를 강제 종료하면, 방금 저장한 역할그룹 · 사용자가 사라졌습니다 (2/2회).
  - `WRITE_DELAY=0` 을 더한 뒤에는 남았습니다 (2/2회).
  - 테스트 `DbDurabilityTest` 가 server 프로필 설정 그대로 '저장 직후 halt(종료 처리 없음) → 다시 열기'를 확인합니다.
- **정상 중지:** `kill.sh` · 재배포는 SIGTERM 을 보내고 40초(`stop_grace_period`) 기다립니다. 포털은 처리 중인 요청을 마치고 DB 를 닫은 뒤 끝납니다 (`server.shutdown: graceful`, 단계별 20초).
- **노드 · 폴더:** `start.sh` 는 `PORTAL_NODE` 에서만 실행되게 막습니다 (설정 파일 · DB 폴더가 그 노드에 있어야 함). 실행할 때 '기존 DB 를 그대로 씁니다' / '새로 만듭니다' 를 보여 줍니다.
- **노드를 옮길 때:** `./kill.sh` → `${PORTAL_HOME}` 을 통째로 새 노드에 복사 → `.env` 의 `PORTAL_NODE` 수정 → `./start.sh`.
- **백업 · 복원:** 아래 'DB 백업 · 복원'.

### DB 백업 · 복원

백업 파일은 서버의 `${PORTAL_HOME}/backup` 에 쌓입니다 (컨테이너 `/app/backup`, DB 폴더와 따로).

| 백업 | 언제 | 보관 |
|---|---|---|
| 수동 | 관리 > DB 백업 > '지금 백업' (메모 가능) | 지울 때까지 |
| 자동 | 매일 03:00 (`portal.backup.cron`, `"-"` 면 끔) | 최근 14개 (`portal.backup.keep-auto`) |
| 업그레이드 전 | 새 버전이 DB 구조를 바꾸기(Flyway 마이그레이션) 직전. 백업에 실패하면 기동을 멈춘다 | 지울 때까지 |
| 복원 전 | `restore.sh` 로 복원하기 직전의 DB | 지울 때까지 |

- 백업은 **포털을 멈추지 않고** 그 순간의 일관된 상태로 뜹니다 (H2 `BACKUP TO`). 파일은 `portal-YYYYMMDD-HHmmss-<종류>.zip`(안에 `portal.mv.db`)이고, 옆의 `.json` 에 메모 · 만든 사람 · DB 버전이 있습니다.
- 화면(관리자만)에서 목록 · 받기 · 삭제를 하고, 남은 디스크 공간과 마지막 복원 결과를 봅니다. 백업 · 삭제 · 복원은 변경 이력에 남습니다.
- 백업에 들어가는 것: 포털 DB (사용자 · 역할그룹 · 권한 · 변경 이력 · AI FAQ). 게이트웨이 설정(Route · Consumer 등)은 APISIX(etcd) 에 있어 들어가지 않습니다.

**복원** (포털이 떠 있는 동안에는 DB 파일을 바꿀 수 없어서 서버에서 합니다, PORTAL_NODE 의 `deploy` 폴더)

```bash
./restore.sh                                   # 백업 목록 (최신 먼저, 종류 · 크기 · 메모)
./restore.sh portal-20261120-030000-auto.zip   # 복원 (yes 확인, -y 를 붙이면 묻지 않음)
```

1. `backup/RESTORE` 에 복원할 파일 이름을 남기고 `./kill.sh` → `./start.sh` 를 실행합니다 (1분 안팎 멈춤).
2. 포털이 뜨면서 **DB 를 열기 전에**:
   - 백업 파일을 꺼내 검사합니다.
   - 지금 DB 를 `*-pre-restore.zip` 으로 따로 남깁니다.
   - 그다음 DB 를 바꿉니다.
3. 결과는 `backup/last-restore.json` · 화면의 '마지막 복원' · 변경 이력(DB 복원)에 남습니다. `restore.sh` 도 결과를 기다려 보여 줍니다.

- 실패하면(파일 없음 · zip 이 아님 · 안에 DB 가 없음) 지금 DB 를 그대로 두고 평소처럼 뜨며, 요청은 `RESTORE.failed` 로 남습니다.
- **되돌리기:** 방금 생긴 `*-pre-restore.zip` 으로 다시 `./restore.sh` 를 실행합니다.
- 다른 곳에 보관한 백업(받기로 내려받은 zip 등)은 `${PORTAL_HOME}/backup` 에 넣으면 목록에 '기타' 로 보이고 복원할 수 있습니다.
- 디스크를 다른 곳에도 남기려면 `${PORTAL_HOME}/backup` 을 정기적으로 다른 서버 · 저장소로 복사하세요 (이 폴더가 있는 디스크가 망가지면 DB 와 백업을 함께 잃습니다).
- PC(bootRun)에서는 `./backup` 폴더를 쓰고, 복원은 `backup/RESTORE` 에 파일 이름을 쓰고 다시 기동하면 됩니다.

### 직접 docker run 으로 띄울 때

```bash
docker run -d --name api-gateway-portal -p 8080:8080 --network <apisix 네트워크> \
  -v /opt/api-gateway-portal/data:/app/data \
  -v /opt/api-gateway-portal/config/application-server.yml:/app/config/application-server.yml:ro \
  <레지스트리>/<경로>/api-gateway-portal:0.1.0
```

- 설정 파일 대신 환경변수도 됩니다: `KNOX_SSO_PRIVATE_KEY`, `APISIX_ADMIN_KEY_DEV/PROD`, `PORTAL_ADMINS`(콤마 구분), `APISIX_DEV_HOST` 등, `FABRIX_ENDPOINT_URL/CLIENT_KEY/OPENAPI_TOKEN`.
- APISIX 쪽 설정도 확인해야 합니다.
  - Admin API `deployment.admin.allow_admin`에 포털 컨테이너의 네트워크 대역이 있어야 합니다.
  - Control API는 기본적으로 `127.0.0.1:9090`에만 열립니다. 다른 컨테이너에서 보려면 `config.yaml`의 `apisix.control.ip`를 `0.0.0.0`으로 바꿔야 합니다.
- 그 밖의 설정은 Spring 환경변수로 덮어씁니다 (예: `PORTAL_GATEWAY_ENVS_DEV_BASE_URL`).

## 테스트

```powershell
.\gradle-local.ps1 test -PskipFrontend
```

모두 111개입니다.

| 테스트 | 확인하는 것 |
|---|---|
| Knox 복호화 | 키 형식, 변조된 데이터 |
| Consumer 변환 | v2/v3 응답, 그룹 철자·위치 변형, 담당자 정렬, **목록 응답에 secret이 없는지** |
| Route 변환 | uri/uris, proxy-rewrite, 전체 허용 · 허용 그룹 없음 구별, 내부용, key 에서 id 보충, **플러그인 원본이 없는지** |
| Consumer 검증·JWT | 필수 키, labels 제약, HS256 서명값, secret 형식 |
| Consumer API | 환경별 권한(상세·수정·삭제·재발급), 서버 필드 제외, 동시 수정 409, 캐시 갱신, 이력 |
| Upstream·Service | 노드 맵·배열·디스커버리, 헬스체커 3.x/2.x, 저장 전 검증, 호스트+포트 주소 조립, **원본 비밀값이 목록에 없는지** |
| Upstream·Service API | 목록 공개, 환경별 상세·등록·수정·삭제 권한, 자동 id 등록, 동시 수정 409, 사용 중 삭제 거절, 헬스 상태 |
| 캐시 | TTL, 새로고침 최소 간격, 실패를 캐시하지 않음 |
| 권한 계산 | 개인 + 그룹 합집합, 출처, 환경 분리, 이력 |
| 보안 | 미로그인 401, 일반 사용자의 관리 API 403, CSRF |
| 로그인 흐름 | 실제 서버 + mock Agent 로 로그인 → 조회 → 로그아웃 |
| 로그인 제한 | EPID 로 등록한 사람만 로그인(안내 문구에 EPID), Knox ID 가 같아도 EPID 가 다르면 차단, 예전 Knox ID 등록 행에 EPID 채움, EPID·Knox ID 관리자, 삭제하면 다음 로그인부터 차단 |
| API 스펙 변환·읽기 | uri · regex_uri · 이름 · 정규화 규칙 (매니저 예시와 같은 결과), YAML/JSON, servers 접두사, Swagger 2.0·깨진 문서 거절 |
| 새 Route with Spec API | OAS_IMPORT 권한(환경별), 이름 차이 · 와일드카드 · 메서드 다름 → 미등록 · 이름 중복, 다른 Service 는 비교 안 함, 등록 후 재비교 일치, **신규 등록 전용 권한(미등록만 등록 · 등록된 경로 409 · Route API 직접 등록 403)**, path_prefix |
| Route 등록 · 수정 분리 | 'Route 등록' 만 → 수정 403, 'Route 수정' 만 → 등록 403, AI 등록 제안도 'Route 등록', V5 마이그레이션(ROUTE_WRITE → ROUTE_CREATE 복사) |
| 운영서버 토큰 생성 | key · exp · 그룹 · labels 같음, jwt-auth · 개인 식별 secret 새로, 응답 · 이력에 비밀값 없음, 이미 있으면 409, 개발 상세조회 + 운영 등록·수정 |
| llm-wiki | 링크 · 각주 · 인용 대조(… 조각), 한국어 bigram BM25, 점검 규칙, 관리자만, CRUD · 동시 수정 409, mock AI 수집 제안 → 저장(원문 연결 · 중복 원문 409), **AI 답변 참고(관련 있으면 넣고 없으면 그대로, 검색 실패해도 답변)** |
| FabriX 클라이언트 | 로컬 HTTP 서버로: 헤더(Bearer 보정, Authorization 없음), isStream, THINK 분리, [DONE] 없는 종료, 200 안의 ERROR · FILTER_INVALID, 401 안내 |
| AI API | 상태, SSE 스트림, 첨부 권한이 없으면 notice, **첨부의 secret · key · Authorization 이 *** 로 가려지는지**, 등록 정보 · 내 권한 프롬프트(담당자 · 비밀값 없음, 길이 제한), 조회 루프(ok · denied), 질문 · 답변의 삭제 구문 차단, 대화 검사 |
| AI 제안 API | 권한 없음 안내(200), 미리보기 → 저장 → 반영 · AI_ACTION 이력, 저장 직전 권한 재확인(403) · 동시 수정(409), 비밀값 · *** patch 거절, 삭제 action 거절, Consumer 등록 secret 서버 생성 |
| 차단 · 가림 | 삭제 구문(여러 줄 curl · 클라이언트 delete() · fetch method · action) 감지와 오탐 없음, Merge Patch, 액션 블록 읽기, FAQ 가림 패턴 |
| DB 백업 · 복원 | 지금 백업 → 목록 · 받기(zip 안에 portal.mv.db) · 삭제 · 이력, 관리자만 · 이름 검사(폴더 밖 차단), 자동 백업 정리(수동은 유지), **기동 직전 복원**(복원 전 DB 보관 · 되돌리기 · 실패 시 지금 DB 유지), 업그레이드 직전 백업 |
| DB 보존 | server 프로필 DB 주소(/app/data · WRITE_DELAY=0), **저장 직후 JVM 강제 종료(halt) 뒤에도 데이터가 남는지**, compose 의 마운트 · 노드 고정 · 종료 대기 |
| AI FAQ API | 질문자 정보 가림 · 작성자 미저장 · 이력에만 등록자, 남의 · 모르는 messageId 거절, 목록 · 상세 누구나, 수정 · 삭제 관리자만 |

## API

| 메서드·경로 | 권한 | 설명 |
|---|---|---|
| `GET /api/auth/config` | 공개 | Knox Agent 접속 정보. CSRF 쿠키도 이때 발급 |
| `POST /api/auth/login` | 공개 | `{key, userInfo}` → 세션 로그인 |
| `GET /api/auth/me`, `POST /api/auth/logout` | 로그인 | 내 정보 / 로그아웃 |
| `GET /api/gateways` | 로그인 | 환경 목록 |
| `GET /api/gateways/{env}/consumers?refresh=` | 로그인 | Consumer 목록 (secret·key·원본 제외) + 내 Consumer 권한 |
| `GET /api/gateways/{env}/{routes\|upstreams\|services}` | 로그인 | 목록 (원본 제외) + 내 권한. Route 는 내부용도 포함(`internal` 표시) |
| `GET /api/gateways/{env}/{routes\|upstreams\|services}/{id}` | 상세조회 | 게이트웨이 원본 |
| `POST /api/gateways/{env}/{routes\|upstreams\|services}` | 등록·수정 | `{resource}` 등록 (id 없으면 게이트웨이가 정함) |
| `PUT /api/gateways/{env}/{routes\|upstreams\|services}/{id}` | 등록·수정 | `{resource, baseUpdateTime}` 수정 |
| `DELETE /api/gateways/{env}/{routes\|upstreams\|services}/{id}` | 삭제 | 삭제 (쓰는 곳이 있으면 게이트웨이가 거절 → 400) |
| `GET /api/gateways/{env}/upstreams/health` | 로그인 | Control API 전체 헬스체커 (upstream 것만) |
| `GET /api/gateways/{env}/upstreams/{id}/health` | Upstream 상세조회 | 노드별 헬스 상태 (체커가 없으면 사유) |
| `GET /api/gateways/{env}/consumers/{username}` | 상세조회 | 게이트웨이 원본 (secret 포함) |
| `GET /api/gateways/{env}/consumers/{username}/token` | 상세조회 | 현재 key·secret 으로 서명한 JWT |
| `POST /api/gateways/{env}/consumers` | 등록·수정 | `{consumer}` 등록 (이미 있으면 409) |
| `PUT /api/gateways/{env}/consumers/{username}` | 등록·수정 | `{consumer, baseUpdateTime}` 수정 |
| `DELETE /api/gateways/{env}/consumers/{username}` | 삭제 | 삭제 |
| `POST /api/gateways/{env}/consumers/{username}/token` | 토큰 재발급 | `{baseUpdateTime}` secret 교체 후 새 토큰 |
| `GET /api/gateways/dev/consumers/{username}/prod` | 개발 상세조회 | 운영에 같은 username 이 있는지 · 내 운영 권한 (비밀값 없음) |
| `POST /api/gateways/dev/consumers/{username}/prod` | 개발 상세조회 + 운영 등록·수정 | 운영서버 토큰 생성 (secret 만 새로, 이미 있으면 409) |
| `GET /api/gateways/{env}/oas` | 로그인 | 새 Route with Spec 화면 준비: 내 권한 + Service 목록(spec_url · name_prefix · path_prefix) |
| `POST /api/gateways/{env}/oas/parse` | 새 Route with Spec 또는 신규 등록 | `{spec, fileName}` 올린 문서, 또는 `{serviceId}` 의 spec_url → API 목록 |
| `POST /api/gateways/{env}/oas/compare` | 새 Route with Spec 또는 신규 등록 | `{serviceId, prefix, ops}` → API 별 판정과 제안 값 |
| `POST /api/gateways/{env}/oas/routes` | 신규 등록 또는 Route 등록 | `{resource}` 미등록 API 만 새 Route 로 (등록된 경로 × 메서드면 409) |
| `/api/admin/wiki/**` | 관리자 | llm-wiki 페이지 CRUD · 검색 · `ingest/preview`(AI 제안) · `ingest/apply` · lint · log · raw |
| `GET /api/ai/status` | 로그인 | AI 설정 여부 · 모델 |
| `POST /api/ai/chat` | 로그인 (첨부 · 조회는 상세조회) | `{messages, model, env, context?}` → `text/event-stream` (context · notice · thinking · delta · lookup · blocked · done{messageId} · error) |
| `POST /api/ai/actions/preview` | 로그인 (권한 없으면 `allowed:false` 안내) | AI 제안 `{action: update\|create, kind, env, id?, patch?\|resource?}` → 바뀌는 항목 · 가린 전후 값 · 검증 오류 |
| `POST /api/ai/actions/apply` | 해당 기능 권한 (다시 확인) | 위 + `baseUpdateTime` → 최신 원본에 적용해 저장. 삭제 action 은 400 |
| `GET /api/faq?q=&category=`, `GET /api/faq/{id}` | 로그인 | AI FAQ 목록 · 상세 |
| `POST /api/faq` | 로그인 | `{messageId, title, category, includeHistory}` 본인이 받은 AI 답변을 가려서 등록 |
| `PUT /api/faq/{id}`, `DELETE /api/faq/{id}` | 관리자 | 제목 · 분류 수정 / 삭제 |
| `GET /api/me/permissions` | 로그인 | 내 소속 그룹과 유효 권한 |
| `GET /api/admin/backups` · `POST` · `GET …/{name}/download` · `DELETE …/{name}` | 관리자 | DB 백업 목록(설정 · 남은 공간 · 마지막 복원) · 지금 백업 `{note}` · 받기 · 삭제 |
| `/api/admin/**` | 관리자 | 아래 참고 |

관리자 API (`/api/admin/**`):
- `GET permissions`: 권한 카탈로그
- 사용자:
  - `GET users?q=`
  - `POST users {epid, name?}`: EPID 로 사전 등록 (name 은 첫 로그인 전 표시용)
  - `GET users/{id}`, `DELETE users/{id}`: 상세 / 삭제 (자기 자신은 삭제 불가)
  - `PUT users/{id}/groups {groupIds}`
  - `PUT users/{id}/permissions {grants:[{code,env}]}`
- 역할그룹:
  - `GET/POST groups`
  - `GET/PUT/DELETE groups/{id}`
  - `PUT groups/{id}/members {userIds}`
  - `PUT groups/{id}/permissions {grants}`
- `GET audit?limit=`: 변경 이력

변경 요청에는 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN` 헤더로 보내야 합니다.

## 권한 카탈로그

권한 목록은 `access/PermissionCode.java`에 있고, 모두 개발/운영 따로 부여합니다.

| 분류 | 권한 | 적용 |
|---|---|---|
| Consumer | 상세조회, 등록·수정, 삭제, 토큰 재발급 | **적용됨** |
| Route | 상세조회, 등록, 수정, 삭제, 새 Route with Spec, 새 Route with Spec 신규 등록 (목록은 누구나) | **적용됨** |
| Service | 상세조회, 등록·수정, 삭제 (목록은 누구나) | **적용됨** |
| Upstream | 상세조회(헬스 상태 포함), 등록·수정, 삭제 (목록·전체 헬스 상태는 누구나) | **적용됨** |
| 기타 | Admin 키 발급 | 미적용 |

- 미적용 권한은 부여 내역만 저장되고, 화면에 '미적용'으로 표시됩니다.
- DB에는 코드 문자열(`CONSUMER_VIEW` 등)로 저장합니다. 그래서 기존 코드 이름은 바꾸지 말고, 필요하면 새 코드를 추가하세요.
- 이전 버전의 `CONSUMER_CREDENTIAL`(인증정보) 부여 내역은 V2 마이그레이션에서 `CONSUMER_TOKEN`(토큰 재발급)으로 옮겼습니다.
- 상세조회(`CONSUMER_VIEW`)는 새로 생긴 권한이라 따로 부여해야 합니다.
- Route 등록(`ROUTE_CREATE`)은 V5 마이그레이션에서 기존 `ROUTE_WRITE`(이제 'Route 수정') 보유자에게 함께 부여했습니다 — 필요 없는 쪽은 관리자가 빼세요.

## 서버에 배포할 때 확인할 것

- **게이트웨이 접근**
  - 포털 서버(컨테이너) IP가 APISIX `deployment.admin.allow_admin`에 있어야 합니다.
  - 포털은 게이트웨이를 프록시 없이 직접 호출합니다.
- **AI**
  - 포털 컨테이너에서 FabriX 주소로 프록시 없이 나갈 수 있어야 합니다.
  - FabriX `x-fabrix-client` 키에는 만료일이 있습니다 (FabrixSample2 의 체험 키는 2026-11-17 만료). 만료되면 답변 대신 'FabriX 인증 실패' 가 보이니 새 키로 바꾸고 `./start.sh` 를 다시 실행합니다.
- **Knox SSO**
  - Windows 사내 PC에서 Knox Portal에 로그인한 상태여야 합니다 (`wss://localhost:29283`).
  - 사외망이나 모바일에서는 로그인할 수 없습니다.
- **재전송 방지**
  - `server` 프로필은 `knox.sso.verify-client-ip: true`이고 `forward-headers-strategy: native`입니다.
  - 리버스 프록시가 `X-Forwarded-For`를 넘겨야 합니다. 프록시가 없는데 IP가 맞지 않으면 `KNOX_SSO_VERIFY_CLIENT_IP=false`로 끌 수 있습니다.
- **HTTPS**
  - `SERVER_SERVLET_SESSION_COOKIE_SECURE=true`를 켭니다.
  - 게이트웨이를 HTTPS로 바꾸면 사내 CA를 JVM truststore에 넣어야 합니다.
- **DB**
  - H2 파일은 `/app/data`(로컬은 `./data`)에 생깁니다.
  - 사내 DB로 옮기려면 `spring.datasource.*`와 JDBC 드라이버만 바꾸면 됩니다 (Flyway 스크립트는 표준 SQL).
