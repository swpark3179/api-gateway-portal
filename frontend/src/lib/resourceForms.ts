/**
 * Route · Upstream · Service 폼 ↔ 게이트웨이 원본 (기존 매니저 routes.rs · upstreams.rs · services.rs 의 폼 규칙).
 * Consumer 와 마찬가지로 바뀐 필드만 원본에 반영한다 — 폼에 없는 키(checks, tls, 다른 플러그인 등)는 그대로 간다.
 */
import type { ResourceAdapter } from "../components/ResourceDetail";
import { findGroups, setGroupsAt, type GroupsLocation } from "./consumerForm";
import type { JsonObject } from "./types";

const isObj = (v: unknown): v is JsonObject => typeof v === "object" && v !== null && !Array.isArray(v);
const str = (v: unknown) => (typeof v === "string" ? v : typeof v === "number" ? String(v) : "");
const ID_RE = /^[a-zA-Z0-9_.-]{1,64}$/;
const bytes = (s: string) => new TextEncoder().encode(s).length;

function setOrRemove(o: JsonObject, key: string, value: string) {
  if (value.trim()) o[key] = value.trim();
  else delete o[key];
}

function changedKeys<F extends object>(base: F, form: F): Set<string> {
  const out = new Set<string>();
  for (const k of Object.keys(form) as (keyof F)[]) {
    if (JSON.stringify(base[k]) !== JSON.stringify(form[k])) out.add(String(k));
  }
  return out;
}

function labelErrors(labels: unknown, errors: string[]) {
  if (labels === undefined || labels === null) return;
  if (!isObj(labels)) {
    errors.push("labels 는 객체여야 합니다.");
    return;
  }
  for (const [k, v] of Object.entries(labels)) {
    if (typeof v !== "string") errors.push(`labels.${k} 는 문자열이어야 합니다.`);
    else if (!/^\S+$/.test(v)) errors.push(`labels.${k} 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.`);
    else if (bytes(v) > 256) errors.push(`labels.${k} 는 256바이트를 넘을 수 없습니다.`);
  }
}

function commonErrors(v: JsonObject, errors: string[]) {
  if (v.id !== undefined && v.id !== null && !(typeof v.id === "number" || (typeof v.id === "string" && ID_RE.test(v.id)))) {
    errors.push("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다.");
  }
  for (const [k, max] of [["name", 100], ["desc", 256]] as const) {
    if (v[k] === undefined || v[k] === null) continue;
    if (typeof v[k] !== "string") errors.push(`${k} 는 문자열이어야 합니다.`);
    else if ((v[k] as string).length > max) errors.push(`${k} 는 ${max}자를 넘을 수 없습니다.`);
  }
  labelErrors(v.labels, errors);
}

// ── Upstream ────────────────────────────────────────────────

export const UPSTREAM_TYPES = ["roundrobin", "chash", "ewma", "least_conn"];

export interface NodeRow {
  host: string;
  port: string;
  weight: string;
}

export interface UpstreamForm {
  id: string;
  name: string;
  desc: string;
  type: string;
  scheme: string;
  nodes: NodeRow[];
  connect: string;
  send: string;
  read: string;
}

/** nodes 맵 {"host:port": weight} · 배열 [{host, port, weight}] 모두 읽는다 */
export function readNodes(up: unknown): NodeRow[] {
  if (!isObj(up)) return [];
  const nodes = up.nodes;
  if (isObj(nodes)) {
    return Object.entries(nodes).map(([key, w]) => {
      const colon = key.lastIndexOf(":");
      const port = colon > 0 && colon > key.lastIndexOf("]") && /^\d+$/.test(key.slice(colon + 1)) ? key.slice(colon + 1) : "";
      return { host: port ? key.slice(0, colon) : key, port, weight: str(w) };
    });
  }
  if (Array.isArray(nodes)) {
    return nodes.filter(isObj).map((n) => ({ host: str(n.host), port: str(n.port), weight: str(n.weight) }));
  }
  return [];
}

function upstreamBodyErrors(v: JsonObject, p: string, errors: string[]) {
  if (v.type !== undefined && !(typeof v.type === "string" && UPSTREAM_TYPES.includes(v.type))) {
    errors.push(`${p}type 은 roundrobin · chash · ewma · least_conn 중 하나여야 합니다.`);
  }
  const discovery = typeof v.service_name === "string" && v.service_name.trim() !== "";
  if (discovery) {
    if (typeof v.discovery_type !== "string" || !v.discovery_type.trim()) errors.push(`${p}service_name 을 쓰면 discovery_type 도 필요합니다.`);
  } else if (v.nodes === undefined || v.nodes === null) {
    errors.push(`필수 키 누락: ${p}nodes (또는 service_name + discovery_type)`);
  } else if (isObj(v.nodes)) {
    if (Object.keys(v.nodes).length === 0) errors.push(`${p}nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.`);
    for (const [k, w] of Object.entries(v.nodes)) {
      if (!Number.isInteger(w) || (w as number) < 0) errors.push(`${p}nodes["${k}"] 의 weight 는 0 이상의 정수여야 합니다.`);
    }
  } else if (Array.isArray(v.nodes)) {
    if (v.nodes.length === 0) errors.push(`${p}nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.`);
    v.nodes.forEach((n, i) => {
      const path = `${p}nodes[${i}]`;
      if (!isObj(n)) return errors.push(`${path} 는 객체여야 합니다.`);
      if (typeof n.host !== "string" || !n.host.trim()) errors.push(`${path}.host 가 비어 있습니다.`);
      if (n.port !== undefined && !(Number.isInteger(n.port) && (n.port as number) >= 1 && (n.port as number) <= 65535)) {
        errors.push(`${path}.port 는 1~65535 정수여야 합니다.`);
      }
      if (n.weight !== undefined && !(Number.isInteger(n.weight) && (n.weight as number) >= 0)) {
        errors.push(`${path}.weight 의 weight 는 0 이상의 정수여야 합니다.`);
      }
    });
  } else {
    errors.push(`${p}nodes 는 {"host:port": weight} 객체나 [{host, port, weight}] 배열이어야 합니다.`);
  }
  if (v.timeout !== undefined && v.timeout !== null) {
    if (!isObj(v.timeout)) errors.push(`${p}timeout 은 객체여야 합니다.`);
    else
      for (const k of ["connect", "send", "read"]) {
        const t = v.timeout[k];
        if (t !== undefined && !(typeof t === "number" && t > 0)) errors.push(`${p}timeout.${k} 은 0 보다 큰 숫자(초)여야 합니다.`);
      }
  }
}

export const upstreamAdapter: ResourceAdapter<UpstreamForm> = {
  kind: "upstreams",
  label: "Upstream",
  jsonHint: "저장할 때 형식, nodes(또는 service_name + discovery_type), type, timeout 을 검사합니다. 헬스체크(checks)·tls 등 폼에 없는 설정은 여기서 편집합니다.",
  template: () => ({
    name: "",
    type: "roundrobin",
    nodes: [{ host: "", port: 8080, weight: 1 }],
    timeout: { connect: 6, send: 6, read: 6 },
  }),
  fromRaw: (raw) => {
    const t = isObj(raw.timeout) ? raw.timeout : {};
    return {
      id: str(raw.id),
      name: str(raw.name),
      desc: str(raw.desc),
      type: str(raw.type) || "roundrobin",
      scheme: str(raw.scheme),
      nodes: readNodes(raw),
      connect: str(t.connect),
      send: str(t.send),
      read: str(t.read),
    };
  },
  changed: changedKeys,
  apply: (raw, base, form, isNew) => {
    const changed = changedKeys(base, form);
    if (changed.size === 0) return raw;
    const out = structuredClone(raw) as JsonObject;
    if (isNew && changed.has("id")) setOrRemove(out, "id", form.id);
    if (changed.has("name")) setOrRemove(out, "name", form.name);
    if (changed.has("desc")) setOrRemove(out, "desc", form.desc);
    if (changed.has("type")) out.type = form.type;
    if (changed.has("scheme")) setOrRemove(out, "scheme", form.scheme);
    if (changed.has("nodes")) {
      // 쓸 때는 배열 표기로 고정한다 (매니저와 같음 — 맵 키에 host:port 를 조립하면 IPv6·포트 없는 노드가 애매해진다)
      out.nodes = form.nodes.map((n) => {
        const node: JsonObject = { host: n.host.trim() };
        if (n.port.trim()) node.port = /^\d+$/.test(n.port.trim()) ? Number(n.port) : n.port.trim();
        node.weight = /^\d+$/.test(n.weight.trim()) ? Number(n.weight) : n.weight.trim() === "" ? 1 : n.weight.trim();
        return node;
      });
    }
    if (changed.has("connect") || changed.has("send") || changed.has("read")) {
      const t: JsonObject = isObj(out.timeout) ? { ...out.timeout } : {};
      for (const k of ["connect", "send", "read"] as const) {
        const v = form[k].trim();
        if (!v) delete t[k];
        else t[k] = Number.isFinite(Number(v)) ? Number(v) : v;
      }
      if (Object.keys(t).length) out.timeout = t;
      else delete out.timeout;
    }
    return out;
  },
  validateForm: (form, isNew) => {
    const errors: string[] = [];
    if (isNew && form.id.trim() && !ID_RE.test(form.id.trim())) errors.push("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다. 비워 두면 게이트웨이가 정합니다.");
    form.nodes.forEach((n, i) => {
      if (!n.host.trim()) errors.push(`노드 ${i + 1}행: host 를 입력하세요.`);
      if (n.port.trim() && !(/^\d+$/.test(n.port.trim()) && Number(n.port) >= 1 && Number(n.port) <= 65535)) errors.push(`노드 ${i + 1}행: port 는 1~65535 입니다.`);
      if (n.weight.trim() && !/^\d+$/.test(n.weight.trim())) errors.push(`노드 ${i + 1}행: weight 는 0 이상의 정수입니다.`);
    });
    for (const [k, label] of [["connect", "connect"], ["send", "send"], ["read", "read"]] as const) {
      const v = form[k].trim();
      if (v && !(Number(v) > 0)) errors.push(`timeout ${label} 은 0 보다 큰 숫자(초)입니다.`);
    }
    return errors;
  },
  validateJson: (v) => {
    if (!isObj(v)) return ["JSON 객체({ ... })가 아닙니다."];
    const errors: string[] = [];
    commonErrors(v, errors);
    upstreamBodyErrors(v, "", errors);
    return errors;
  },
};

// ── Service ─────────────────────────────────────────────────

export interface ServiceForm {
  id: string;
  name: string;
  desc: string;
  upstreamId: string;
  specUrl: string;
  namePrefix: string;
  pathPrefix: string;
  logKey: string;
  jwtAuth: boolean;
  personalAuth: boolean;
}

const plugin = (raw: JsonObject, name: string) => (isObj(raw.plugins) ? raw.plugins[name] : undefined);

export const serviceAdapter: ResourceAdapter<ServiceForm> = {
  kind: "services",
  label: "Service",
  jsonHint: "저장할 때 형식, upstream_id, 인라인 upstream 의 nodes, labels 를 검사합니다. 폼에 없는 플러그인·설정은 여기서 편집합니다.",
  template: () => ({ name: "", plugins: { "jwt-auth": {} } }),
  fromRaw: (raw) => {
    const labels = isObj(raw.labels) ? raw.labels : {};
    const log = plugin(raw, "shi-log");
    return {
      id: str(raw.id),
      name: str(raw.name),
      desc: str(raw.desc),
      upstreamId: str(raw.upstream_id),
      specUrl: str(labels.spec_url),
      namePrefix: str(labels.name_prefix),
      pathPrefix: str(labels.path_prefix),
      logKey: isObj(log) ? str(log.key) : "",
      jwtAuth: plugin(raw, "jwt-auth") !== undefined,
      personalAuth: plugin(raw, "shi-personal-auth") !== undefined,
    };
  },
  changed: changedKeys,
  apply: (raw, base, form, isNew) => {
    const changed = changedKeys(base, form);
    if (changed.size === 0) return raw;
    const out = structuredClone(raw) as JsonObject;
    if (isNew && changed.has("id")) setOrRemove(out, "id", form.id);
    if (changed.has("name")) setOrRemove(out, "name", form.name);
    if (changed.has("desc")) setOrRemove(out, "desc", form.desc);
    if (changed.has("upstreamId")) setOrRemove(out, "upstream_id", form.upstreamId);
    if (changed.has("specUrl") || changed.has("namePrefix") || changed.has("pathPrefix")) {
      const labels: JsonObject = isObj(out.labels) ? { ...out.labels } : {};
      if (changed.has("specUrl")) setOrRemove(labels, "spec_url", form.specUrl);
      if (changed.has("namePrefix")) setOrRemove(labels, "name_prefix", form.namePrefix);
      if (changed.has("pathPrefix")) setOrRemove(labels, "path_prefix", form.pathPrefix);
      if (Object.keys(labels).length) out.labels = labels;
      else delete out.labels;
    }
    if (changed.has("logKey") || changed.has("jwtAuth") || changed.has("personalAuth")) {
      const plugins: JsonObject = isObj(out.plugins) ? { ...out.plugins } : {};
      if (changed.has("jwtAuth")) {
        if (form.jwtAuth) plugins["jwt-auth"] ??= {};
        else delete plugins["jwt-auth"];
      }
      if (changed.has("personalAuth")) {
        if (form.personalAuth) plugins["shi-personal-auth"] ??= {};
        else delete plugins["shi-personal-auth"];
      }
      if (changed.has("logKey")) {
        // log-key 를 비우면 shi-log 를 뗀다 (매니저와 같음). 값이 있으면 key 만 갈아 끼우고 다른 옵션은 둔다
        if (form.logKey.trim()) plugins["shi-log"] = { ...(isObj(plugins["shi-log"]) ? plugins["shi-log"] : {}), key: form.logKey.trim() };
        else delete plugins["shi-log"];
      }
      if (Object.keys(plugins).length) out.plugins = plugins;
      else delete out.plugins;
    }
    return out;
  },
  validateForm: (form, isNew) => {
    const errors: string[] = [];
    if (isNew && form.id.trim() && !ID_RE.test(form.id.trim())) errors.push("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다. 비워 두면 게이트웨이가 정합니다.");
    for (const [label, v] of [["spec_url", form.specUrl], ["name 접두어", form.namePrefix], ["경로 접두사", form.pathPrefix]] as const) {
      if (v.trim() && /\s/.test(v.trim())) errors.push(`${label} 에는 공백을 넣을 수 없습니다. (게이트웨이 labels 제약)`);
    }
    if (form.pathPrefix.trim() && !form.pathPrefix.trim().startsWith("/")) errors.push("경로 접두사는 / 로 시작해야 합니다. (예: /api/v1/erp)");
    return errors;
  },
  validateJson: (v) => {
    if (!isObj(v)) return ["JSON 객체({ ... })가 아닙니다."];
    const errors: string[] = [];
    commonErrors(v, errors);
    if (v.upstream_id !== undefined && v.upstream_id !== null && !(typeof v.upstream_id === "number" || (typeof v.upstream_id === "string" && ID_RE.test(v.upstream_id)))) {
      errors.push("upstream_id 형식이 올바르지 않습니다.");
    }
    if (v.upstream !== undefined && v.upstream !== null) {
      if (!isObj(v.upstream)) errors.push("upstream 은 객체여야 합니다.");
      else upstreamBodyErrors(v.upstream, "upstream.", errors);
    }
    if (v.plugins !== undefined && v.plugins !== null && !isObj(v.plugins)) errors.push("plugins 는 객체여야 합니다.");
    return errors;
  },
};

// ── Route ───────────────────────────────────────────────────

export const METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"];
const ALL_METHODS = [...METHODS, "CONNECT", "TRACE", "PURGE"];
const ROUTE_AUTH = "shi-auth";
const ROUTE_GROUPS = "allowed_groups";
const PERSONAL = "shi-personal-auth";

export interface RouteForm {
  id: string;
  name: string;
  desc: string;
  /** uri, 여러 개면 콤마로 (저장할 때 uris 배열) */
  uri: string;
  /** 비어 있으면 모든 메서드 */
  methods: string[];
  serviceId: string;
  enabled: boolean;
  rewriteMode: "none" | "uri" | "regex";
  rewriteUri: string;
  regexFrom: string;
  regexTo: string;
  /** groups = 권한그룹 지정(shi-auth), public = 전체 허용(shi-auth 없음) */
  authMode: "groups" | "public";
  groups: string[];
  personalAuth: boolean;
}

/** 권한그룹 자리 — 화면이 그룹을 되쓸 위치. 원본에서 찾고, 없으면 shi-auth.allowed_groups */
export function routeGroupsLocation(raw: JsonObject): GroupsLocation {
  return findGroups(raw, ROUTE_AUTH, ROUTE_GROUPS).loc;
}

/** 권한 검사가 붙어 있는가 (매니저 groups_slot_present) — 그룹 키가 없어도 플러그인이 있으면 검사는 살아 있다 */
export function routeHasAuth(raw: JsonObject): boolean {
  const loc = routeGroupsLocation(raw);
  if (!loc.plugin) return loc.key in raw;
  return isObj(raw.plugins) && loc.plugin in raw.plugins;
}

function rewriteOf(raw: JsonObject): JsonObject {
  return isObj(raw.plugins) && isObj(raw.plugins["proxy-rewrite"]) ? (raw.plugins["proxy-rewrite"] as JsonObject) : {};
}

export const routeAdapter: ResourceAdapter<RouteForm> = {
  kind: "routes",
  label: "Route",
  jsonHint: "저장할 때 형식, uri(또는 uris), methods, status, service_id·upstream_id, proxy-rewrite.regex_uri 짝을 검사합니다. 폼에 없는 플러그인·설정은 여기서 편집합니다.",
  template: () => ({ name: "", uri: "/", status: 1, plugins: { [ROUTE_AUTH]: { [ROUTE_GROUPS]: [] } } }),
  fromRaw: (raw) => {
    const pr = rewriteOf(raw);
    const regex = Array.isArray(pr.regex_uri) ? pr.regex_uri.map(str) : [];
    const uris = Array.isArray(raw.uris) ? raw.uris.map(str) : [];
    return {
      id: str(raw.id),
      name: str(raw.name),
      desc: str(raw.desc),
      uri: typeof raw.uri === "string" ? raw.uri : uris.join(", "),
      methods: Array.isArray(raw.methods) ? raw.methods.map(str) : [],
      serviceId: str(raw.service_id),
      enabled: raw.status === undefined || raw.status === 1,
      rewriteMode: regex.length >= 2 ? "regex" : typeof pr.uri === "string" && pr.uri !== "" ? "uri" : "none",
      rewriteUri: str(pr.uri),
      regexFrom: regex[0] ?? "",
      regexTo: regex[1] ?? "",
      authMode: routeHasAuth(raw) ? "groups" : "public",
      groups: findGroups(raw, ROUTE_AUTH, ROUTE_GROUPS).groups,
      personalAuth: isObj(raw.plugins) && PERSONAL in raw.plugins,
    };
  },
  changed: changedKeys,
  apply: (raw, base, form, isNew) => {
    const changed = changedKeys(base, form);
    if (changed.size === 0) return raw;
    const out = structuredClone(raw) as JsonObject;
    const plugins = (): JsonObject => (isObj(out.plugins) ? out.plugins : (out.plugins = {}));
    if (isNew && changed.has("id")) setOrRemove(out, "id", form.id);
    if (changed.has("name")) setOrRemove(out, "name", form.name);
    if (changed.has("desc")) setOrRemove(out, "desc", form.desc);
    if (changed.has("uri")) {
      // 콤마가 있으면 uris 배열, 아니면 uri 하나 (매니저와 같음)
      const list = form.uri.split(",").map((u) => u.trim()).filter(Boolean);
      if (form.uri.includes(",")) {
        delete out.uri;
        out.uris = list;
      } else {
        delete out.uris;
        out.uri = form.uri.trim();
      }
    }
    if (changed.has("methods")) {
      if (form.methods.length) out.methods = METHODS.filter((m) => form.methods.includes(m)).concat(form.methods.filter((m) => !METHODS.includes(m)));
      else delete out.methods; // 없으면 모든 메서드
    }
    if (changed.has("serviceId")) setOrRemove(out, "service_id", form.serviceId);
    if (changed.has("enabled")) out.status = form.enabled ? 1 : 0;
    if (["rewriteMode", "rewriteUri", "regexFrom", "regexTo"].some((k) => changed.has(k))) {
      const p = plugins();
      const pr: JsonObject = isObj(p["proxy-rewrite"]) ? { ...(p["proxy-rewrite"] as JsonObject) } : {};
      if (form.rewriteMode === "regex") {
        delete pr.uri;
        // 첫 쌍만 폼에서 고치고, 셋째 이후 쌍은 그대로 둔다
        const rest = Array.isArray(pr.regex_uri) ? (pr.regex_uri as unknown[]).slice(2) : [];
        pr.regex_uri = [form.regexFrom.trim(), form.regexTo.trim(), ...rest];
      } else if (form.rewriteMode === "uri") {
        delete pr.regex_uri;
        pr.uri = form.rewriteUri.trim();
      } else {
        delete pr.uri;
        delete pr.regex_uri;
      }
      if (Object.keys(pr).length) p["proxy-rewrite"] = pr;
      else delete p["proxy-rewrite"];
    }
    if (changed.has("authMode") || changed.has("groups")) {
      const loc = routeGroupsLocation(raw);
      if (form.authMode === "public") {
        // 전체 허용 = 권한 검사 플러그인을 통째로 뗀다 (allowed_groups: [] 는 정반대로 '아무도 못 들어옴')
        const p = plugins();
        delete p[ROUTE_AUTH];
        if (!loc.plugin) delete out[loc.key];
        else delete p[loc.plugin];
      } else {
        setGroupsAt(out, loc, form.groups);
      }
    }
    if (changed.has("personalAuth")) {
      const p = plugins();
      if (form.personalAuth) p[PERSONAL] ??= {};
      else delete p[PERSONAL];
    }
    if (isObj(out.plugins) && Object.keys(out.plugins).length === 0) delete out.plugins;
    return out;
  },
  validateForm: (form, isNew) => {
    const errors: string[] = [];
    if (isNew && form.id.trim() && !ID_RE.test(form.id.trim())) errors.push("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다. 비워 두면 게이트웨이가 정합니다.");
    const uris = form.uri.split(",").map((u) => u.trim()).filter(Boolean);
    if (uris.length === 0) errors.push("uri 를 입력하세요.");
    if (form.rewriteMode === "uri" && !form.rewriteUri.trim()) errors.push("proxy-rewrite uri 를 입력하세요. (쓰지 않으려면 '없음')");
    if (form.rewriteMode === "regex" && (!form.regexFrom.trim() || !form.regexTo.trim())) errors.push("regex_uri 는 패턴과 치환을 모두 입력하세요.");
    return errors;
  },
  validateJson: (v) => {
    if (!isObj(v)) return ["JSON 객체({ ... })가 아닙니다."];
    const errors: string[] = [];
    commonErrors(v, errors);
    const hasUri = v.uri !== undefined && v.uri !== null;
    const hasUris = v.uris !== undefined && v.uris !== null;
    if (!hasUri && !hasUris) errors.push("필수 키 누락: uri (또는 uris)");
    if (hasUri && !(typeof v.uri === "string" && v.uri.trim())) errors.push("uri 는 비어 있지 않은 문자열이어야 합니다.");
    if (hasUris && !(Array.isArray(v.uris) && v.uris.length > 0 && v.uris.every((u) => typeof u === "string" && u.trim()))) {
      errors.push("uris 는 비어 있지 않은 문자열 배열이어야 합니다.");
    }
    if (v.methods !== undefined && v.methods !== null) {
      if (!Array.isArray(v.methods)) errors.push("methods 는 배열이어야 합니다.");
      else for (const m of v.methods) if (typeof m !== "string" || !ALL_METHODS.includes(m)) errors.push(`methods 에 알 수 없는 값이 있습니다: ${String(m)}`);
    }
    if (v.status !== undefined && v.status !== null && v.status !== 0 && v.status !== 1) errors.push("status 는 1(활성) 또는 0(비활성)이어야 합니다.");
    for (const ref of ["service_id", "upstream_id"]) {
      const r = v[ref];
      if (r !== undefined && r !== null && !(typeof r === "number" || (typeof r === "string" && ID_RE.test(r)))) errors.push(`${ref} 형식이 올바르지 않습니다.`);
    }
    if (v.upstream !== undefined && v.upstream !== null) {
      if (!isObj(v.upstream)) errors.push("upstream 은 객체여야 합니다.");
      else upstreamBodyErrors(v.upstream, "upstream.", errors);
    }
    if (v.plugins !== undefined && v.plugins !== null) {
      if (!isObj(v.plugins)) errors.push("plugins 는 객체여야 합니다.");
      else {
        const pr = v.plugins["proxy-rewrite"];
        const re = isObj(pr) ? pr.regex_uri : undefined;
        if (re !== undefined && !(Array.isArray(re) && re.length >= 2 && re.length % 2 === 0)) {
          errors.push("plugins.proxy-rewrite.regex_uri 는 [패턴, 치환, …] 짝수 개 배열이어야 합니다.");
        }
      }
    }
    return errors;
  },
};
