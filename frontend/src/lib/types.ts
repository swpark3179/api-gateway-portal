// 백엔드 API 응답 타입 (Java record 와 1:1)

export type Env = "dev" | "prod";

export interface Me {
  userId: number;
  /** EPID (EP_USERID) — 사용자 등록 기준 */
  epid: string | null;
  loginId: string;
  name: string | null;
  deptName: string | null;
  email: string | null;
  admin: boolean;
  loginAt: string;
}

export interface SsoConfig {
  systemId: string;
  agentUrl: string;
  agentTimeoutMs: number;
}

// ── 게이트웨이 ──────────────────────────────────────────

export interface GatewayInfo {
  env: Env;
  label: string;
  configured: boolean;
}

export interface Contact {
  name: string;
  dept: string;
}

export interface ConsumerSummary {
  username: string;
  desc: string;
  groups: string[];
  contacts: Contact[];
  hasJwtAuth: boolean;
  hasPersonalAuth: boolean;
  /** epoch 초 */
  updateTime: number | null;
}

/** 이 환경에서 내가 쓸 수 있는 Consumer 기능 (설정 관리자는 모두 true) */
export interface ConsumerPermissions {
  view: boolean;
  write: boolean;
  delete: boolean;
  token: boolean;
}

export interface ConsumerList {
  env: Env;
  label: string;
  fetchedAt: string;
  gatewayVersion: string | null;
  total: number;
  items: ConsumerSummary[];
  permissions: ConsumerPermissions;
}

export interface RouteSummary {
  id: string;
  name: string;
  /** uri, 없으면 uris 를 ", " 로 이은 값 */
  uri: string;
  desc: string;
  methods: string[];
  /** 1 = 활성, 0 = 비활성 */
  status: number;
  serviceId: string;
  /** Route 가 직접 쓰는 upstream_id (없으면 "" — Service 의 upstream 을 쓴다) */
  upstreamId: string;
  /** plugins.proxy-rewrite.uri */
  rewrite: string;
  /** plugins.proxy-rewrite.regex_uri (패턴, 치환, 패턴, 치환 …) */
  rewriteRegex: string[];
  groups: string[];
  /** 권한 검사(shi-auth)가 붙어 있는가. false = 그룹 제한 없이 호출 가능 */
  hasAuth: boolean;
  hasPersonalAuth: boolean;
  /** name 이 internal- 로 시작하는 게이트웨이 내부용 */
  internal: boolean;
  updateTime: number | null;
}

/** Route 목록 응답 (Upstream · Service 와 같은 형식 — 내 Route 권한 포함) */
export type RouteList = ResourceList<RouteSummary>;

// ── Upstream · Service ──────────────────────────────────

export interface ResourcePermissions {
  view: boolean;
  /** 새로 등록 (Route 는 'Route 등록', Upstream · Service 는 등록·수정 권한) */
  create: boolean;
  /** 기존 리소스 수정 */
  write: boolean;
  delete: boolean;
}

export interface UpstreamNode {
  host: string;
  port: number | null;
  weight: number | null;
}

export interface UpstreamSummary {
  id: string;
  name: string;
  desc: string;
  type: string;
  scheme: string;
  nodes: UpstreamNode[];
  /** 10.0.0.1:8080 외 2 */
  nodeLabel: string;
  timeout: { connect: number | null; send: number | null; read: number | null };
  activeCheck: boolean;
  passiveCheck: boolean;
  serviceName: string;
  discoveryType: string;
  updateTime: number | null;
}

export interface ServiceSummary {
  id: string;
  name: string;
  desc: string;
  upstreamId: string;
  /** 인라인 upstream 의 노드 표시 (없으면 "") */
  inlineUpstream: string;
  specUrl: string;
  namePrefix: string;
  /** labels.path_prefix — 새 Route with Spec 의 경로 접두사 기본값 */
  pathPrefix: string;
  logKey: string;
  hasJwtAuth: boolean;
  hasPersonalAuth: boolean;
  plugins: string[];
  updateTime: number | null;
}

export interface ResourceList<T> {
  env: Env;
  label: string;
  fetchedAt: string;
  gatewayVersion: string | null;
  total: number;
  items: T[];
  permissions: ResourcePermissions;
}

export interface ResourceDetail {
  env: Env;
  label: string;
  id: string;
  raw: JsonObject;
  fetchedAt: string;
  permissions: ResourcePermissions;
}

export interface HealthNode {
  host: string;
  ip: string;
  port: number | null;
  /** healthy · unhealthy · mostly_healthy · mostly_unhealthy · unknown */
  status: string;
  success: number | null;
  httpFailure: number | null;
  tcpFailure: number | null;
  timeoutFailure: number | null;
}

export interface HealthChecker {
  srcType: string;
  srcId: string;
  kind: string;
  nodes: HealthNode[];
}

export interface HealthList {
  env: Env;
  checkedAt: string;
  checkers: HealthChecker[];
}

export interface HealthReport {
  checker: HealthChecker | null;
  message: string;
}

/** 게이트웨이 원본 객체 (secret 포함) */
export type JsonObject = Record<string, unknown>;

export interface ConsumerDetail {
  env: Env;
  label: string;
  username: string;
  raw: JsonObject;
  fetchedAt: string;
  permissions: ConsumerPermissions;
}

export interface JwtToken {
  token: string;
  alg: string;
  key: string;
  nbf: number;
  exp: number;
  payload: string;
}

export interface ReissueResult {
  token: JwtToken;
  detail: ConsumerDetail;
}

// ── 권한 ────────────────────────────────────────────────

export interface PermissionInfo {
  code: string;
  category: string;
  label: string;
  description: string;
  /** 포털이 이 권한으로 실제 기능을 막는가 (false 면 해당 기능이 아직 없어 표시만 한다) */
  enforced: boolean;
}

export interface EnvInfo {
  env: Env;
  label: string;
}

export interface Catalog {
  permissions: PermissionInfo[];
  envs: EnvInfo[];
}

export interface Grant {
  code: string;
  env: Env;
}

export interface PermissionSource {
  type: "ADMIN" | "USER" | "GROUP";
  groupId: number | null;
  name: string;
}

export interface EffectiveGrant {
  code: string;
  env: Env;
  sources: PermissionSource[];
}

export interface EffectivePermissions {
  admin: boolean;
  grants: EffectiveGrant[];
}

export interface MyPermissions extends Catalog {
  groups: GroupRef[];
  effective: EffectivePermissions;
}

// ── 사용자 / 역할그룹 ───────────────────────────────────

export interface GroupRef {
  id: number;
  name: string;
}

export interface UserRef {
  id: number;
  epid: string | null;
  /** EPID 로 등록하고 아직 로그인하지 않았으면 null */
  loginId: string | null;
  name: string | null;
  deptName: string | null;
}

export interface UserRow {
  id: number;
  /** EPID (등록 기준). 예전에 Knox ID 로 등록하고 아직 로그인하지 않은 사용자는 null */
  epid: string | null;
  /** Knox ID. EPID 로 등록하고 아직 로그인하지 않았으면 null */
  loginId: string | null;
  name: string | null;
  deptName: string | null;
  sabun: string | null;
  email: string | null;
  admin: boolean;
  /** 사전 등록 후 아직 로그인하지 않음 */
  registered: boolean;
  lastLoginAt: string | null;
  groups: GroupRef[];
  directGrantCount: number;
}

export interface UserDetail {
  id: number;
  epid: string | null;
  loginId: string | null;
  name: string | null;
  nameEn: string | null;
  deptName: string | null;
  compName: string | null;
  sabun: string | null;
  email: string | null;
  admin: boolean;
  firstLoginAt: string | null;
  lastLoginAt: string | null;
  createdAt: string;
  createdBy: string;
  groups: GroupRef[];
  grants: Grant[];
  effective: EffectivePermissions;
}

export interface GroupRow {
  id: number;
  name: string;
  description: string | null;
  memberCount: number;
  grantCount: number;
  updatedAt: string;
  updatedBy: string;
}

export interface GroupDetail {
  id: number;
  name: string;
  description: string | null;
  createdAt: string;
  createdBy: string;
  updatedAt: string;
  updatedBy: string;
  members: UserRef[];
  grants: Grant[];
}

export interface AuditRow {
  id: number;
  at: string;
  actor: string;
  action: string;
  target: string;
  detail: string | null;
}

/** 백엔드 오류 응답 */
export interface ApiErrorBody {
  error: string;
  message: string;
  env?: Env;
  /** 검증 실패 항목 (error = VALIDATION) */
  details?: string[];
}

// ── 새 Route with Spec (OasController) ──────────────────

export interface OasServiceInfo {
  id: string;
  name: string;
  namePrefix: string;
  /** labels.path_prefix — 경로 접두사 기본값 (비었으면 스펙 servers[0].url 경로) */
  pathPrefix: string;
  specUrl: string;
}

export interface OasContext {
  env: Env;
  label: string;
  /** 화면을 쓸 수 있다 (OAS_IMPORT 또는 OAS_ROUTE_CREATE) */
  canImport: boolean;
  /** 미등록 API 를 'Route 등록' 권한 없이 등록할 수 있다 (OAS_ROUTE_CREATE) */
  canSpecCreate: boolean;
  /** Route 상세조회 · 등록 · 수정 · 삭제 */
  routes: ResourcePermissions;
  services: OasServiceInfo[];
}

export interface OasOp {
  path: string;
  method: string;
  operationId: string;
  summary: string;
}

export interface OasDoc {
  title: string;
  version: string;
  openapi: string;
  serverPrefix: string;
  ops: OasOp[];
  warnings: string[];
}

export interface OasParseResponse {
  doc: OasDoc;
  source: { kind: "file" | "url"; name: string };
}

export interface OasAttrs {
  name: string;
  uri: string;
  desc: string;
  /** proxy-rewrite.uri (regex 를 쓰면 "") */
  rewrite: string;
  rewriteRegex: string[];
}

export type OasVerdict = "SAME" | "DIFF" | "UNREGISTERED";
export type OasField = "name" | "uri" | "rewrite" | "desc";

export interface OasRow {
  method: string;
  path: string;
  fullPath: string;
  operationId: string;
  summary: string;
  verdict: OasVerdict;
  changed: OasField[];
  wildcard: boolean;
  siblings: number;
  dupName: boolean;
  spec: OasAttrs;
  route: { id: string; attrs: OasAttrs; status: number; methods: string[]; internal: boolean } | null;
}

export interface OasCompareResult {
  env: Env;
  label: string;
  service: OasServiceInfo;
  prefix: string;
  routesFetchedAt: string;
  routeCount: number;
  rows: OasRow[];
  counts: { total: number; same: number; diff: number; unregistered: number };
}

// ── AI ──────────────────────────────────────────

export interface AiStatus {
  enabled: boolean;
  mock: boolean;
  models: { key: string; label: string }[];
}

export type AiContextKind = "consumer" | "route" | "service" | "upstream";

/** AI 가 답변 안에 쓰는 ```portal-action 블록 */
export interface AiAction {
  action: "view" | "update" | "create" | string;
  kind: string;
  env?: string;
  id?: string;
  patch?: JsonObject;
  resource?: JsonObject;
  summary?: string;
}

/** 조회 요청 처리 결과 (SSE lookup) */
export interface AiLookup {
  kind: string;
  env: string;
  id: string;
  label: string;
  status: "ok" | "denied" | "missing" | "error";
  message: string;
}

export interface AiActionPreview {
  allowed: boolean;
  message: string | null;
  missing: { code: string; label: string }[];
  action: string;
  kind: string;
  env: Env;
  id: string;
  label: string;
  prod: boolean;
  before: JsonObject | null;
  after: JsonObject | null;
  changes: string[];
  baseUpdateTime: number | null;
  errors: string[];
  link: string | null;
}

export interface AiActionApplied {
  id: string;
  label: string;
  link: string;
  message: string;
}

// ── AI FAQ ─────────────────────────────────────────────

export interface FaqTurn {
  role: "user" | "assistant";
  content: string;
}

export interface FaqRow {
  id: number;
  title: string;
  category: string;
  preview: string;
  createdAt: string;
  updatedAt: string;
}

export interface FaqList {
  items: FaqRow[];
  categories: string[];
}

export interface FaqDetail {
  id: number;
  title: string;
  category: string;
  turns: FaqTurn[];
  model: string | null;
  createdAt: string;
  updatedAt: string;
}

// ── DB 백업 ────────────────────────────────────────────

export type BackupKind = "manual" | "auto" | "upgrade" | "pre-restore" | "external";

export interface BackupRow {
  name: string;
  kind: BackupKind;
  note: string | null;
  actor: string | null;
  createdAt: string;
  size: number;
  schemaVersion: string | null;
}

export interface RestoreResult {
  status: "ok" | "failed";
  from: string;
  safety: string | null;
  message: string;
  at: string;
  audited: boolean;
}

export interface BackupList {
  supported: boolean;
  dir: string;
  cron: string;
  zone: string;
  keepAuto: number;
  freeBytes: number;
  schemaVersion: string | null;
  lastRestore: RestoreResult | null;
  items: BackupRow[];
}

// ── Consumer 운영서버 토큰 생성 ──────────────────────────

export interface ConsumerProdStatus {
  label: string;
  exists: boolean;
  updateTime: number | null;
  /** 운영 'Consumer 등록·수정' 권한 */
  canCreate: boolean;
  /** 운영 'Consumer 상세조회' 권한 */
  canView: boolean;
}

// ── llm-wiki (관리자) ───────────────────────────────────

export type WikiType = "source" | "entity" | "concept" | "synthesis";

export interface WikiMeta {
  types: WikiType[];
  statuses: string[];
  sourceTypes: string[];
  entityKinds: string[];
}

export interface WikiPageRow {
  slug: string;
  type: WikiType;
  title: string;
  summary: string;
  status: string;
  kind: string | null;
  sourceDate: string | null;
  updatedAt: string;
}

export interface WikiPageInput {
  slug: string;
  type: WikiType;
  title: string;
  summary: string;
  status: string;
  kind: string;
  aliases: string[];
  tags: string[];
  sources: string[];
  supersededBy: string;
  sourceType: string;
  sourceDate: string;
  body: string;
}

export interface WikiPageDetail {
  slug: string;
  type: WikiType;
  title: string;
  summary: string;
  status: string;
  kind: string | null;
  aliases: string[];
  tags: string[];
  sources: string[];
  supersededBy: string | null;
  rawId: number | null;
  sourceType: string | null;
  sourceDate: string | null;
  body: string;
  createdAt: string;
  updatedAt: string;
  updatedBy: string;
  backlinks: WikiPageRow[];
  brokenLinks: string[];
}

export interface WikiHit {
  slug: string;
  type: WikiType;
  title: string;
  summary: string;
  status: string;
  score: number;
  snippet: string;
}

export interface WikiRawView {
  id: number;
  title: string;
  fileName: string | null;
  sourceType: string;
  sourceDate: string | null;
  content: string;
  sha256: string;
  createdAt: string;
  createdBy: string;
}

export interface WikiLogRow {
  id: number;
  op: string;
  title: string;
  detail: string | null;
  actor: string;
  createdAt: string;
}

export interface WikiLintIssue {
  code: string;
  severity: "error" | "warning" | "info";
  slug: string;
  message: string;
}

export interface WikiLintReport {
  checkedAt: string;
  pageCount: number;
  errors: number;
  warnings: number;
  infos: number;
  issues: WikiLintIssue[];
}

export interface WikiRawInput {
  title: string;
  fileName: string;
  sourceType: string;
  sourceDate: string;
  content: string;
  model: "default" | "complex";
}

export interface WikiProposedPage {
  op: "create" | "update";
  page: WikiPageInput;
  current: { title: string; summary: string; status: string; body: string; updatedAt: string } | null;
  warnings: string[];
  errors: string[];
}

export interface WikiProposal {
  classification: string;
  report: string;
  pages: WikiProposedPage[];
  notes: string[];
  warnings: string[];
  sha256: string;
  model: string;
}

export interface WikiApplied {
  rawId: number;
  created: string[];
  updated: string[];
}
