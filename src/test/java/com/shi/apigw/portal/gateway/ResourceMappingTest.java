package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Upstream · Service 요약, 헬스체커 해석, 저장 전 검증, 접속 주소 조립 */
class ResourceMappingTest {

    final ObjectMapper mapper = new ObjectMapper();

    JsonNode json(String s) throws Exception {
        return mapper.readTree(s.replace('\'', '"'));
    }

    @Test
    @DisplayName("Upstream: nodes 맵·배열, 노드 표시, timeout, checks, 디스커버리, 기본 type")
    void upstream() throws Exception {
        UpstreamSummary map = UpstreamSummary.of(json("{'id':'u1','nodes':{'10.0.0.1:8080':1,'[::1]:9000':2,'host-only':1},"
                + "'timeout':{'connect':3,'read':10},'checks':{'active':{},'passive':{}},'update_time':9}"));
        assertThat(map.type()).isEqualTo("roundrobin");
        assertThat(map.nodes()).containsExactly(new UpstreamSummary.Node("10.0.0.1", 8080, 1),
                new UpstreamSummary.Node("[::1]", 9000, 2), new UpstreamSummary.Node("host-only", null, 1));
        assertThat(map.nodeLabel()).isEqualTo("10.0.0.1:8080 외 2");
        assertThat(map.timeout()).isEqualTo(new UpstreamSummary.Timeout(3.0, null, 10.0));
        assertThat(map.activeCheck()).isTrue();
        assertThat(map.passiveCheck()).isTrue();

        UpstreamSummary arr = UpstreamSummary.of(json("{'id':7,'type':'chash','nodes':[{'host':'a','port':80,'weight':1}],"
                + "'tls':{'client_key':'SECRET-KEY'}}"));
        assertThat(arr.id()).isEqualTo("7");
        assertThat(arr.nodeLabel()).isEqualTo("a:80");
        assertThat(arr.activeCheck()).isFalse();
        assertThat(mapper.writeValueAsString(arr)).doesNotContain("SECRET-KEY", "tls");

        UpstreamSummary dns = UpstreamSummary.of(json("{'id':'d','service_name':'x.consul','discovery_type':'dns'}"));
        assertThat(dns.nodes()).isEmpty();
        assertThat(dns.serviceName()).isEqualTo("x.consul");
        assertThat(dns.discoveryType()).isEqualTo("dns");
    }

    @Test
    @DisplayName("Service: upstream_id, 인라인 upstream, labels(spec_url·name_prefix), shi-log key, 플러그인 이름만")
    void service() throws Exception {
        ServiceSummary s = ServiceSummary.of(json("{'id':'s1','name':'ERP','upstream_id':12,"
                + "'labels':{'spec_url':' http://x/api ','name_prefix':'EP_'},"
                + "'plugins':{'jwt-auth':{},'shi-log':{'key':'erp'},'proxy-rewrite':{'headers':{'X':'SECRET-HEADER'}}}}"));
        assertThat(s.upstreamId()).isEqualTo("12");
        assertThat(s.specUrl()).isEqualTo("http://x/api");
        assertThat(s.namePrefix()).isEqualTo("EP_");
        assertThat(s.logKey()).isEqualTo("erp");
        assertThat(s.hasJwtAuth()).isTrue();
        assertThat(s.hasPersonalAuth()).isFalse();
        assertThat(s.plugins()).containsExactly("jwt-auth", "shi-log", "proxy-rewrite");
        assertThat(mapper.writeValueAsString(s)).doesNotContain("SECRET-HEADER");

        assertThat(ServiceSummary.of(json("{'id':'s2','upstream':{'nodes':{'10.0.0.9:80':1}}}")).inlineUpstream())
                .isEqualTo("10.0.0.9:80");
    }

    @Test
    @DisplayName("헬스체커: 3.x(name·status·counter)와 2.x(src_type·healthy_nodes) 모두 읽는다")
    void health() throws Exception {
        UpstreamHealth.Checker v3 = UpstreamHealth.parse(json("{'name':'/apisix/upstreams/1','type':'http','nodes':["
                + "{'ip':'10.0.0.1','port':80,'hostname':'web1','status':'healthy','counter':{'success':3,'tcp_failure':0}},"
                + "{'ip':'10.0.0.2','port':80,'status':'unhealthy'}]}"));
        assertThat(v3.srcType()).isEqualTo("upstreams");
        assertThat(v3.srcId()).isEqualTo("1");
        assertThat(v3.nodes().get(0).host()).isEqualTo("web1");
        assertThat(v3.nodes().get(0).success()).isEqualTo(3);
        assertThat(v3.nodes().get(1).status()).isEqualTo("unhealthy");

        UpstreamHealth.Checker v2 = UpstreamHealth.parse(json("{'name':'upstream#/upstreams/2','src_type':'upstreams','src_id':'2',"
                + "'nodes':[{'host':'10.0.0.1','port':80},{'host':'10.0.0.2','port':80}],'healthy_nodes':[{'host':'10.0.0.1','port':80}]}"));
        assertThat(v2.srcId()).isEqualTo("2");
        assertThat(v2.nodes()).extracting(UpstreamHealth.HealthNode::status).containsExactly("healthy", "unhealthy");

        assertThat(UpstreamHealth.parseList(json("{}"))).isEmpty();
    }

    @Test
    @DisplayName("검증: Upstream nodes·type·timeout, Service 인라인 upstream·upstream_id, id 형식")
    void validator() throws Exception {
        assertThat(ResourceValidator.validate(ResourceKind.UPSTREAM, json("{'name':'x','nodes':[{'host':'a','port':80,'weight':1}]}"))).isEmpty();
        assertThat(ResourceValidator.validate(ResourceKind.UPSTREAM, json("{'name':'x'}")))
                .containsExactly("필수 키 누락: nodes (또는 service_name + discovery_type)");
        assertThat(ResourceValidator.validate(ResourceKind.UPSTREAM,
                json("{'type':'random','nodes':[{'host':'','port':70000,'weight':-1}],'timeout':{'connect':0}}")))
                .containsExactly("type 은 roundrobin · chash · ewma · least_conn 중 하나여야 합니다.",
                        "nodes[0].host 가 비어 있습니다.", "nodes[0].port 는 1~65535 정수여야 합니다.",
                        "nodes[0].weight 의 weight 는 0 이상의 정수여야 합니다.", "timeout.connect 은 0 보다 큰 숫자(초)여야 합니다.");
        assertThat(ResourceValidator.validate(ResourceKind.UPSTREAM, json("{'service_name':'x'}")))
                .containsExactly("service_name 을 쓰면 discovery_type 도 필요합니다.");
        assertThat(ResourceValidator.validate(ResourceKind.UPSTREAM, json("{'nodes':{}}")))
                .containsExactly("nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.");

        assertThat(ResourceValidator.validate(ResourceKind.SERVICE, json("{'name':'s','upstream_id':'u1','plugins':{}}"))).isEmpty();

        assertThat(ResourceValidator.validate(ResourceKind.ROUTE, json("{'uri':'/a','methods':['GET'],'status':1,'service_id':'s1'}"))).isEmpty();
        assertThat(ResourceValidator.validate(ResourceKind.ROUTE, json("{'uris':['/a','/b']}"))).isEmpty();
        assertThat(ResourceValidator.validate(ResourceKind.ROUTE, json(
                "{'methods':'GET','status':2,'plugins':{'proxy-rewrite':{'regex_uri':['^/a']}}}")))
                .containsExactly("필수 키 누락: uri (또는 uris)", "methods 는 배열이어야 합니다.",
                        "status 는 1(활성) 또는 0(비활성)이어야 합니다.",
                        "plugins.proxy-rewrite.regex_uri 는 [패턴, 치환, …] 짝수 개 배열이어야 합니다.");
        assertThat(ResourceValidator.validate(ResourceKind.SERVICE, json("{'id':'bad id','upstream':{'nodes':[]},'labels':{'a':'b c'}}")))
                .containsExactly("id 는 1~64자의 영문·숫자·-·_·. 만 쓸 수 있습니다.",
                        "labels.a 에는 공백을 넣을 수 없고 빈 값일 수 없습니다.", "upstream.nodes 가 비어 있습니다. 노드를 하나 이상 넣으세요.");
    }

    @Test
    @DisplayName("접속 주소: host + 포트로 만들고, base-url · control-url 을 적으면 그쪽이 우선한다")
    void addresses() {
        GatewayProperties.EnvConfig docker = new GatewayProperties.EnvConfig("개발", null, "apisix-dev", 9180, 9090, null, null, "k");
        assertThat(docker.adminBase()).isEqualTo("http://apisix-dev:9180/apisix/admin");
        assertThat(docker.controlBase()).isEqualTo("http://apisix-dev:9090");
        assertThat(docker.configured()).isTrue();

        GatewayProperties.EnvConfig noControl = new GatewayProperties.EnvConfig("개발", "HTTPS", "gw", 9180, null, null, null, "");
        assertThat(noControl.adminBase()).isEqualTo("https://gw:9180/apisix/admin");
        assertThat(noControl.controlBase()).isNull();
        assertThat(noControl.configured()).as("Admin 키가 없으면 미설정").isFalse();

        GatewayProperties.EnvConfig override = new GatewayProperties.EnvConfig("운영", "http", "ignored", 1, 2,
                "http://10.0.0.1:9080/apisix/admin/", "10.0.0.1:9090/v1/healthcheck", "k");
        assertThat(override.adminBase()).isEqualTo("http://10.0.0.1:9080/apisix/admin");
        assertThat(override.controlBase()).isEqualTo("http://10.0.0.1:9090");
        assertThat(override.toString()).doesNotContain("k]").contains("adminKey=****");
    }
}
