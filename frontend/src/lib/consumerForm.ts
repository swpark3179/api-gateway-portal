/**
 * Consumer 폼 ↔ 게이트웨이 원본 JSON.
 *
 * 규칙은 기존 api-gateway-manager 와 같다 (src-tauri/src/apisix/models.rs · consumers.rs).
 *  - 권한그룹은 읽은 자리(plugin·key·배열/CSV 형태) 그대로 되쓴다 — 표준 위치로 "정규화"하면 키가 둘로 갈라진다.
 *  - 담당자는 labels 의 name{n}/dept{n} 만 1..N 으로 다시 번호를 매기고, 다른 라벨은 그대로 둔다.
 *  - jwt-auth 의 다른 설정(algorithm 등)과 다른 플러그인은 건드리지 않는다.
 *
 * 화면은 원본 전체를 편집한다. 폼에서 **바꾼 필드만** 원본에 반영하므로, 아무것도 안 바꾸면
 * 결과 JSON 이 원본과 글자 하나까지 같다 (그래야 JSON 탭의 변경 표시가 정확하다).
 */
import type { JsonObject } from "./types";

export interface ContactRow {
  name: string;
  dept: string;
}

export interface ConsumerForm {
  username: string;
  desc: string;
  key: string;
  secret: string;
  /** 입력 중에는 빈 칸이 가능해야 해서 문자열로 든다 */
  exp: string;
  groups: string[];
  contacts: ContactRow[];
  personalAuth: boolean;
  personalSecret: string;
}

/** 권한그룹이 저장돼 있던 자리 */
export interface GroupsLocation {
  /** 플러그인 이름. "" 이면 최상위 키 */
  plugin: string;
  key: string;
  /** 콤마 구분 문자열로 저장돼 있었는가 */
  asCsv: boolean;
}

const AUTH_PLUGIN = "jwt-auth";
const GROUPS_KEY = "auth_groups";
const PERSONAL_PLUGIN = "shi-personal-auth";
const GROUP_KEYS = ["auth-groups", "auth_groups", "authGroups", "allowed_groups", "allowed-groups", "groups"];
export const USERNAME_RE = /^[a-zA-Z0-9_-]+$/;
const DEFAULT_EXP = 86400;

const isObj = (v: unknown): v is JsonObject => typeof v === "object" && v !== null && !Array.isArray(v);
const str = (v: unknown) => (typeof v === "string" ? v : "");

export const pretty = (v: unknown) => JSON.stringify(v, null, 2);

/** 32자 hex secret (매니저의 gen_secret 과 같은 형식) */
export function genSecret(): string {
  const buf = new Uint8Array(16);
  crypto.getRandomValues(buf);
  return [...buf].map((b) => b.toString(16).padStart(2, "0")).join("");
}

/** 새 Consumer 의 시작 JSON */
export function newConsumerTemplate(): JsonObject {
  return {
    id: "",
    username: "",
    desc: "",
    plugins: { [AUTH_PLUGIN]: { key: "", secret: genSecret(), exp: DEFAULT_EXP, [GROUPS_KEY]: [] } },
  };
}

// ── 권한그룹 ────────────────────────────────────────────────

function toStringList(v: unknown): string[] | null {
  if (Array.isArray(v)) {
    return v
      .filter((x) => typeof x === "string" || typeof x === "number")
      .map((x) => String(x).trim())
      .filter(Boolean);
  }
  if (typeof v === "string") {
    return v
      .split(/[,; ]/)
      .map((x) => x.trim())
      .filter(Boolean);
  }
  return null;
}

/**
 * preferred 플러그인 우선 → 다른 플러그인 → 최상위. 값이 있는 자리 우선, 없으면 키가 있는 첫 자리, 그것도 없으면 기본 위치.
 * Consumer 는 jwt-auth.auth_groups, Route 는 shi-auth.allowed_groups 가 기본이다.
 */
export function findGroups(raw: JsonObject, preferred = AUTH_PLUGIN, defaultKey = GROUPS_KEY): { groups: string[]; loc: GroupsLocation } {
  let emptyHit: GroupsLocation | null = null;
  const probe = (container: unknown, plugin: string) => {
    if (!isObj(container)) return null;
    for (const k of [defaultKey, ...GROUP_KEYS]) {
      if (!(k in container)) continue;
      const list = toStringList(container[k]);
      if (list === null) continue;
      const loc = { plugin, key: k, asCsv: typeof container[k] === "string" };
      if (list.length) return { groups: list, loc };
      emptyHit ??= loc;
    }
    return null;
  };
  const plugins = raw.plugins;
  if (isObj(plugins)) {
    const found = probe(plugins[preferred], preferred);
    if (found) return found;
    for (const [name, pv] of Object.entries(plugins)) {
      if (name === preferred) continue;
      const f = probe(pv, name);
      if (f) return f;
    }
  }
  const top = probe(raw, "");
  if (top) return top;
  return { groups: [], loc: emptyHit ?? { plugin: preferred, key: defaultKey, asCsv: false } };
}

export function setGroupsAt(out: JsonObject, loc: GroupsLocation, groups: string[]) {
  const value = loc.asCsv ? groups.join(",") : [...groups];
  if (!loc.plugin) {
    out[loc.key] = value;
    return;
  }
  const plugins = isObj(out.plugins) ? out.plugins : (out.plugins = {});
  const p = isObj(plugins[loc.plugin]) ? (plugins[loc.plugin] as JsonObject) : (plugins[loc.plugin] = {});
  p[loc.key] = value;
}

// ── 담당자 (labels.name{n} / dept{n}) ───────────────────────

/** `name12` → 12. 앞자리 0(name01)·0·숫자 아님은 담당자 키가 아니다 */
function labelIndex(key: string, prefix: string): number | null {
  if (!key.startsWith(prefix)) return null;
  const rest = key.slice(prefix.length);
  if (!/^\d{1,9}$/.test(rest)) return null;
  const n = Number(rest);
  return n >= 1 && String(n) === rest ? n : null;
}

export function contactsOf(raw: JsonObject): ContactRow[] {
  if (!isObj(raw.labels)) return [];
  const acc = new Map<number, ContactRow>();
  for (const [k, v] of Object.entries(raw.labels)) {
    if (typeof v !== "string" || !v.trim()) continue;
    const n = labelIndex(k, "name");
    const d = n === null ? labelIndex(k, "dept") : null;
    if (n !== null) acc.set(n, { ...(acc.get(n) ?? { name: "", dept: "" }), name: v.trim() });
    else if (d !== null) acc.set(d, { ...(acc.get(d) ?? { name: "", dept: "" }), dept: v.trim() });
  }
  return [...acc.entries()].sort((a, b) => a[0] - b[0]).map(([, c]) => c);
}

function setContacts(out: JsonObject, contacts: ContactRow[]) {
  const labels: JsonObject = isObj(out.labels) ? { ...out.labels } : {};
  for (const k of Object.keys(labels)) {
    if (labelIndex(k, "name") !== null || labelIndex(k, "dept") !== null) delete labels[k];
  }
  let n = 0;
  for (const c of contacts) {
    const name = c.name.trim();
    const dept = c.dept.trim();
    if (!name && !dept) continue;
    n++;
    if (name) labels[`name${n}`] = name;
    if (dept) labels[`dept${n}`] = dept;
  }
  if (Object.keys(labels).length) out.labels = labels;
  else delete out.labels;
}

// ── 원본 → 폼 ───────────────────────────────────────────────

export function fromRaw(raw: JsonObject): { form: ConsumerForm; loc: GroupsLocation } {
  const plugins = isObj(raw.plugins) ? raw.plugins : {};
  const jwt = isObj(plugins[AUTH_PLUGIN]) ? (plugins[AUTH_PLUGIN] as JsonObject) : {};
  const personal = plugins[PERSONAL_PLUGIN];
  const { groups, loc } = findGroups(raw);
  return {
    loc,
    form: {
      username: str(raw.username),
      desc: str(raw.desc),
      key: str(jwt.key),
      secret: str(jwt.secret),
      exp: jwt.exp === undefined || jwt.exp === null ? "" : String(jwt.exp),
      groups,
      contacts: contactsOf(raw),
      personalAuth: personal !== undefined,
      personalSecret: isObj(personal) ? str(personal.secret) : "",
    },
  };
}

// ── 폼 → 원본 (바뀐 필드만) ─────────────────────────────────

const sameList = (a: string[], b: string[]) => a.length === b.length && a.every((x, i) => x === b[i]);
const sameContacts = (a: ContactRow[], b: ContactRow[]) =>
  a.length === b.length && a.every((x, i) => x.name === b[i].name && x.dept === b[i].dept);

export function changedFields(base: ConsumerForm, form: ConsumerForm): Set<keyof ConsumerForm> {
  const out = new Set<keyof ConsumerForm>();
  (["username", "desc", "key", "secret", "exp", "personalAuth", "personalSecret"] as const).forEach((k) => {
    if (base[k] !== form[k]) out.add(k);
  });
  if (!sameList(base.groups, form.groups)) out.add("groups");
  if (!sameContacts(base.contacts, form.contacts)) out.add("contacts");
  return out;
}

/**
 * @param raw  게이트웨이 원본 (또는 새 Consumer 템플릿)
 * @param base raw 에서 읽은 폼 — 이것과 다른 필드만 반영한다
 */
export function applyForm(raw: JsonObject, base: ConsumerForm, form: ConsumerForm, loc: GroupsLocation, isNew: boolean): JsonObject {
  const changed = changedFields(base, form);
  if (changed.size === 0) return raw;
  const out = structuredClone(raw) as JsonObject;
  const plugins = () => (isObj(out.plugins) ? out.plugins : (out.plugins = {}));
  const jwt = () => {
    const p = plugins();
    return isObj(p[AUTH_PLUGIN]) ? (p[AUTH_PLUGIN] as JsonObject) : (p[AUTH_PLUGIN] = {});
  };

  if (changed.has("username")) {
    out.username = form.username.trim();
    if (isNew) out.id = form.username.trim(); // 새 Consumer 의 id 는 username 과 같다
  }
  if (changed.has("desc")) out.desc = form.desc;
  if (changed.has("key")) jwt().key = form.key.trim();
  if (changed.has("secret")) jwt().secret = form.secret.trim();
  if (changed.has("exp")) {
    const t = form.exp.trim();
    jwt().exp = /^\d+$/.test(t) ? Number(t) : t; // 숫자가 아니면 그대로 넣어 검증에서 걸리게 한다
  }
  if (changed.has("groups")) setGroupsAt(out, loc, form.groups);
  if (changed.has("contacts")) setContacts(out, form.contacts);
  if (changed.has("personalAuth") || changed.has("personalSecret")) {
    const p = plugins();
    if (form.personalAuth) {
      const prev = isObj(p[PERSONAL_PLUGIN]) ? (p[PERSONAL_PLUGIN] as JsonObject) : {};
      p[PERSONAL_PLUGIN] = { ...prev, secret: form.personalSecret.trim() };
    } else {
      delete p[PERSONAL_PLUGIN];
    }
  }
  return out;
}

// ── 검증 (서버 ConsumerValidator 와 같은 규칙) ──────────────

const bytes = (s: string) => new TextEncoder().encode(s).length;

/** JSON 탭 저장 전 검증: 필수 키 desc, id, username, plugins.jwt-auth(exp, key, secret) */
export function validateConsumerJson(v: unknown): string[] {
  const errors: string[] = [];
  if (!isObj(v)) return ["JSON 객체({ ... })가 아닙니다."];
  const text = (o: JsonObject, k: string, path: string, nonEmpty: boolean) => {
    if (!(k in o)) {
      errors.push(`필수 키 누락: ${path}`);
      return false;
    }
    if (typeof o[k] !== "string") {
      errors.push(`${path} 는 문자열이어야 합니다.`);
      return false;
    }
    if (nonEmpty && !(o[k] as string).trim()) {
      errors.push(`${path} 는 비어 있을 수 없습니다.`);
      return false;
    }
    return true;
  };
  text(v, "desc", "desc", false);
  text(v, "id", "id", true);
  if (text(v, "username", "username", true) && !USERNAME_RE.test(v.username as string)) {
    errors.push("username 은 영문·숫자·_·- 만 쓸 수 있습니다.");
  }
  const plugins = v.plugins;
  if (!("plugins" in v)) errors.push("필수 키 누락: plugins.jwt-auth");
  else if (!isObj(plugins)) errors.push("plugins 는 객체여야 합니다.");
  else if (!(AUTH_PLUGIN in plugins)) errors.push("필수 키 누락: plugins.jwt-auth");
  else if (!isObj(plugins[AUTH_PLUGIN])) errors.push("plugins.jwt-auth 는 객체여야 합니다.");
  else {
    const jwt = plugins[AUTH_PLUGIN] as JsonObject;
    if (!("exp" in jwt)) errors.push("필수 키 누락: plugins.jwt-auth.exp");
    else if (!Number.isInteger(jwt.exp) || (jwt.exp as number) <= 0) errors.push("plugins.jwt-auth.exp 는 1 이상의 정수(초)여야 합니다.");
    text(jwt, "key", "plugins.jwt-auth.key", true);
    text(jwt, "secret", "plugins.jwt-auth.secret", true);
  }
  if ("labels" in v && v.labels !== null) {
    if (!isObj(v.labels)) errors.push("labels 는 객체여야 합니다.");
    else
      for (const [k, val] of Object.entries(v.labels)) {
        if (typeof val !== "string") errors.push(`labels.${k} 는 문자열이어야 합니다.`);
        else if (!/^\S+$/.test(val)) errors.push(`labels.${k} 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.`);
        else if (bytes(val) > 256) errors.push(`labels.${k} 는 256바이트를 넘을 수 없습니다.`);
      }
  }
  return errors;
}

/** 폼 탭 저장 전 검증 (입력 칸 기준으로 알기 쉽게) */
export function validateForm(form: ConsumerForm): string[] {
  const errors: string[] = [];
  if (!form.username.trim()) errors.push("username 을 입력하세요.");
  else if (!USERNAME_RE.test(form.username.trim())) errors.push("username 은 영문·숫자·_·- 만 쓸 수 있습니다.");
  if (!form.key.trim()) errors.push("jwt-auth key 를 입력하세요.");
  if (!form.secret.trim()) errors.push("jwt-auth secret 을 입력하세요. ('생성' 버튼으로 만들 수 있습니다)");
  if (!/^\d+$/.test(form.exp.trim()) || Number(form.exp) <= 0) errors.push("exp 는 1 이상의 정수(초)로 입력하세요.");
  form.contacts.forEach((c, i) => {
    for (const [label, v] of [["성명", c.name], ["부서", c.dept]] as const) {
      const t = v.trim();
      if (t && /\s/.test(t)) errors.push(`담당자 ${i + 1}행 ${label}에는 공백을 넣을 수 없습니다. (게이트웨이 labels 제약)`);
      else if (bytes(t) > 256) errors.push(`담당자 ${i + 1}행 ${label}은 256바이트를 넘을 수 없습니다.`);
    }
  });
  if (form.personalAuth && !form.personalSecret.trim()) errors.push("개인 식별기능을 켜면 secret 이 필요합니다.");
  return errors;
}

/** JSON 문법 오류를 줄·칸으로 알려 준다 */
export function parseJson(text: string): { value?: unknown; error?: string } {
  try {
    return { value: JSON.parse(text) };
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e);
    const m = msg.match(/position (\d+)/);
    if (m) {
      const pos = Number(m[1]);
      const before = text.slice(0, pos);
      const line = before.split("\n").length;
      const col = pos - before.lastIndexOf("\n");
      return { error: `JSON 형식 오류 (${line}행 ${col}열): ${msg}` };
    }
    return { error: `JSON 형식 오류: ${msg}` };
  }
}
