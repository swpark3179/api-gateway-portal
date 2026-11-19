package com.shi.apigw.portal.oas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shi.apigw.portal.oas.OasParser.OasDoc;
import com.shi.apigw.portal.web.ApiException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스펙 경로 → Route 값 변환 규칙 (기존 매니저 oas.rs 의 예시와 같은 결과) + 스펙 읽기 */
class OasRulesTest {

    @Test
    @DisplayName("uri: 끝 파라미터는 *, 중간 파라미터는 :name, 접두사는 한 번만 '/' 로 잇는다")
    void apisixUri() {
        assertThat(OasRules.toApisixUri("/pets/{id}")).isEqualTo("/pets/*");
        assertThat(OasRules.toApisixUri("/pets/{pet-id}/toys")).isEqualTo("/pets/:petid/toys");
        assertThat(OasRules.toApisixUri(OasRules.joinPath("/v1/", "pets"))).isEqualTo("/v1/pets");
        assertThat(OasRules.joinPath("v1", "/pets")).isEqualTo("/v1/pets");
        assertThat(OasRules.joinPath("", "/pets")).isEqualTo("/pets");
        assertThat(OasRules.toApisixUri("/")).isEqualTo("/");
    }

    @Test
    @DisplayName("proxy-rewrite: 파라미터가 없으면 null(uri 를 쓴다), 있으면 접두사를 포함한 패턴과 접두사를 뺀 치환")
    void rewriteRegex() {
        assertThat(OasRules.toRewriteRegex("/evcp", "/Vendor/CMCTB_VENDOR_GRP/{VNDRCD}"))
                .containsExactly("^/evcp/Vendor/CMCTB_VENDOR_GRP/(.*)", "/Vendor/CMCTB_VENDOR_GRP/$1");
        assertThat(OasRules.toRewriteRegex("/api/v1", "/a/{x}/b.json/{y}"))
                .containsExactly("^/api/v1/a/([^/]+)/b\\.json/(.*)", "/a/$1/b.json/$2");
        assertThat(OasRules.toRewriteRegex("/v1", "/pets")).isNull();
    }

    @Test
    @DisplayName("이름: Service 접두어를 그대로, 없으면 경로 접두사를 대문자+'/'. 끝 파라미터 하나만 빼고 100자")
    void names() {
        assertThat(OasRules.suggestedName("EP_", "/v1", "/orders/{id}/items")).isEqualTo("EP_orders/{id}/items");
        assertThat(OasRules.suggestedName("", "/v1", "/Vendor/GRP/{CD}")).isEqualTo("V1/Vendor/GRP");
        assertThat(OasRules.suggestedName(null, "", "/a/{x}/{y}")).isEqualTo("a/{x}");
        assertThat(OasRules.suggestedName(null, "", "/{id}")).isEqualTo("{id}");
        assertThat(OasRules.suggestedName("가", "", "/" + "나".repeat(200))).hasSize(100);
        assertThat(OasRules.specDesc("  주문\n  목록  ")).isEqualTo("주문 목록");
    }

    @Test
    @DisplayName("정규화: {x} · :x · 중간 * 는 같은 것, 끝 * 는 접두 일치. 쿼리·끝 '/' 무시, 대소문자 구분")
    void normalize() {
        assertThat(OasRules.normalize("/pets/{id}").norm()).isEqualTo("/pets/{}");
        assertThat(OasRules.normalize("/pets/:id/").norm()).isEqualTo("/pets/{}");
        OasRules.Norm wild = OasRules.normalize("/v1/:id/items/*");
        assertThat(wild.wildcard()).isTrue();
        assertThat(wild.prefix()).isEqualTo("/v1/{}/items/");
        assertThat(wild.matches("/v1/{}/items/{}/x")).isTrue();
        assertThat(wild.matches("/v1/{}/items")).isFalse();
        assertThat(OasRules.normalize("/Pets?x=1").norm()).isEqualTo("/Pets");
        assertThat(OasRules.normalize("/Pets").matches("/pets")).isFalse();
    }

    @Test
    @DisplayName("스펙 읽기: YAML · JSON, servers[0] 경로를 접두사로, $ref 경로는 건너뛰고 안내, description 대체")
    void parse() throws IOException {
        OasParser parser = new OasParser(new ObjectMapper());
        String yaml = new String(getClass().getResourceAsStream("/oas/erp-openapi.yaml").readAllBytes(),
                StandardCharsets.UTF_8);
        OasDoc doc = parser.parse(yaml);
        assertThat(doc.title()).isEqualTo("ERP Order API");
        assertThat(doc.serverPrefix()).isEqualTo("/api/v1/erp");
        assertThat(doc.ops()).extracting(o -> o.method() + " " + o.path()).containsExactly(
                "GET /orders", "POST /orders", "GET /orders/{orderId}", "PATCH /orders/{orderId}",
                "GET /orders/{orderId}/items", "GET /invoices", "DELETE /invoices/{invoiceId}");
        assertThat(doc.ops().get(3).summary()).startsWith("주문 일부 수정");
        assertThat(doc.warnings()).hasSize(1).first().asString().contains("$ref");

        OasDoc json = parser.parse("{\"openapi\":\"3.1.0\",\"servers\":[{\"url\":\"https://{host}/v1\"}],"
                + "\"paths\":{\"/a\":{\"get\":{}}}}");
        assertThat(json.serverPrefix()).isEmpty();
        assertThat(json.warnings()).anyMatch(w -> w.contains("변수"));
        assertThat(json.ops()).extracting(OasParser.OasOp::method).isEqualTo(List.of("GET"));
    }

    @Test
    @DisplayName("Swagger 2.0 · openapi 없음 · API 없음 · 깨진 YAML 은 이유와 함께 거절")
    void parseRejects() {
        OasParser parser = new OasParser(new ObjectMapper());
        assertThatThrownBy(() -> parser.parse("swagger: '2.0'\npaths: {}"))
                .isInstanceOf(ApiException.class).hasMessageContaining("Swagger 2.0");
        assertThatThrownBy(() -> parser.parse("info: {title: x}"))
                .isInstanceOf(ApiException.class).hasMessageContaining("OpenAPI 3.x");
        assertThatThrownBy(() -> parser.parse("openapi: 3.0.0\npaths: {}"))
                .isInstanceOf(ApiException.class).hasMessageContaining("하나도 없습니다");
        assertThatThrownBy(() -> parser.parse("openapi: 3.0.0\npaths: [unclosed"))
                .isInstanceOf(ApiException.class).hasMessageContaining("형식");
        assertThatThrownBy(() -> parser.parse("a: &a [*a, *a]\nopenapi: 3.0.0"))
                .isInstanceOf(ApiException.class);
    }
}
