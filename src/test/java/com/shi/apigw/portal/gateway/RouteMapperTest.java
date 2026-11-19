package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RouteMapperTest {

    final ObjectMapper mapper = new ObjectMapper();

    JsonNode json(String s) throws Exception {
        return mapper.readTree(s.replace('\'', '"'));
    }

    RouteSummary route(String s) throws Exception {
        return RouteMapper.toSummary(json(s));
    }

    @Test
    @DisplayName("기본 필드: id(문자/숫자), name, uri, methods, status(없으면 1), service_id, 수정시각")
    void basicFields() throws Exception {
        RouteSummary r = route("{'id':1001,'name':'EP_A','desc':'설명','uri':'/api/a','methods':['GET','POST'],"
                + "'service_id':7,'create_time':100,'update_time':200}");
        assertThat(r.id()).isEqualTo("1001");
        assertThat(r.name()).isEqualTo("EP_A");
        assertThat(r.desc()).isEqualTo("설명");
        assertThat(r.uri()).isEqualTo("/api/a");
        assertThat(r.methods()).containsExactly("GET", "POST");
        assertThat(r.status()).isEqualTo(1);
        assertThat(r.serviceId()).isEqualTo("7");
        assertThat(r.updateTime()).isEqualTo(200L);
        assertThat(route("{'id':'x','status':0}").status()).isZero();
    }

    @Test
    @DisplayName("uri 가 없으면 uris 를 ', ' 로 잇는다. proxy-rewrite 의 uri 와 regex_uri 를 읽는다")
    void urisAndRewrite() throws Exception {
        RouteSummary r = route("{'uris':['/a','/a/*'],'plugins':{'proxy-rewrite':{'regex_uri':['^/a/(.*)','/b/$1']}}}");
        assertThat(r.uri()).isEqualTo("/a, /a/*");
        assertThat(r.rewrite()).isEmpty();
        assertThat(r.rewriteRegex()).containsExactly("^/a/(.*)", "/b/$1");
        assertThat(route("{'uri':'/x','plugins':{'proxy-rewrite':{'uri':'/y'}}}").rewrite()).isEqualTo("/y");
    }

    @Test
    @DisplayName("권한: shi-auth 없음 = 전체 허용, shi-auth 에 빈 allowed_groups = 허용 그룹 없음(호출 불가)")
    void authSlot() throws Exception {
        RouteSummary open = route("{'uri':'/p','plugins':{'proxy-rewrite':{'uri':'/q'}}}");
        assertThat(open.hasAuth()).isFalse();
        assertThat(open.groups()).isEmpty();

        RouteSummary closed = route("{'plugins':{'shi-auth':{'allowed_groups':[]}}}");
        assertThat(closed.hasAuth()).isTrue();
        assertThat(closed.groups()).isEmpty();

        RouteSummary noKey = route("{'plugins':{'shi-auth':{}}}");
        assertThat(noKey.hasAuth()).as("키가 없어도 플러그인이 붙어 있으면 검사는 살아 있다").isTrue();

        RouteSummary g = route("{'plugins':{'shi-auth':{'allowed_groups':'ERP, ORDER'}}}");
        assertThat(g.hasAuth()).isTrue();
        assertThat(g.groups()).containsExactly("ERP", "ORDER");
    }

    @Test
    @DisplayName("internal- 로 시작하는 Route 는 내부용으로 표시한다 (대소문자 무시)")
    void internal() throws Exception {
        assertThat(route("{'name':'internal-health'}").internal()).isTrue();
        assertThat(route("{'name':'Internal-Metrics'}").internal()).isTrue();
        assertThat(route("{'name':'EP_internal-x'}").internal()).isFalse();
    }

    @Test
    @DisplayName("value 에 id 가 없으면 key(/apisix/routes/42)에서 채운다. 직렬화 결과에 플러그인 원본이 없다")
    void idFromKeyAndNoRaw() throws Exception {
        List<JsonNode> items = ConsumerMapper.extractList(json("{'list':[{'key':'/apisix/routes/42','value':{'name':'n',"
                + "'plugins':{'proxy-rewrite':{'uri':'/u','headers':{'set':{'Authorization':'Bearer SECRET-TOKEN'}}}}}}]}"));
        RouteSummary r = RouteMapper.toSummary(items.get(0));
        assertThat(r.id()).isEqualTo("42");
        assertThat(mapper.writeValueAsString(r)).doesNotContain("SECRET-TOKEN", "headers", "plugins");
    }
}
