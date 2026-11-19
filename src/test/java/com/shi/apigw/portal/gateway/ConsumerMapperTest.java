package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsumerMapperTest {

    final ObjectMapper mapper = new ObjectMapper();

    JsonNode json(String s) throws Exception {
        return mapper.readTree(s.replace('\'', '"'));
    }

    @Test
    @DisplayName("v3 목록 응답 {list:[{key,value}]} 에서 value 만 뽑는다")
    void extractsV3() throws Exception {
        JsonNode resp = json("{'total':2,'list':[{'key':'/apisix/consumers/a','value':{'username':'a'}},"
                + "{'key':'/apisix/consumers/b','value':{'username':'b'}}]}");

        assertThat(ConsumerMapper.extractList(resp)).extracting(n -> n.get("username").asText())
                .containsExactly("a", "b");
    }

    @Test
    @DisplayName("v2 목록 응답 {node:{nodes:[...]}} 와 단건 node 객체, value 래핑 없는 항목도 처리한다")
    void extractsV2AndBareItems() throws Exception {
        assertThat(ConsumerMapper.extractList(json("{'node':{'nodes':[{'key':'k','value':{'username':'a'}},{'username':'b'}]}}")))
                .extracting(n -> n.get("username").asText()).containsExactly("a", "b");
        assertThat(ConsumerMapper.extractList(json("{'node':{'key':'k','value':{'username':'only'}}}")))
                .extracting(n -> n.get("username").asText()).containsExactly("only");
        assertThat(ConsumerMapper.extractList(json("{'list':[]}"))).isEmpty();
        assertThat(ConsumerMapper.extractList(json("{}"))).isEmpty();
    }

    @Test
    @DisplayName("그룹은 jwt-auth.auth_groups 를 우선하고, 다른 철자·다른 플러그인·최상위 순으로 찾는다")
    void findsGroupsInVariousPlaces() throws Exception {
        assertThat(groups("{'plugins':{'jwt-auth':{'auth_groups':['A','B']}}}")).containsExactly("A", "B");
        assertThat(groups("{'plugins':{'jwt-auth':{'auth-groups':['H']}}}")).containsExactly("H");
        assertThat(groups("{'plugins':{'jwt-auth':{'authGroups':['C']}}}")).containsExactly("C");
        assertThat(groups("{'plugins':{'jwt-auth':{},'shi-auth':{'allowed_groups':['QA']}}}")).containsExactly("QA");
        assertThat(groups("{'plugins':{'key-auth':{}},'groups':['TOP']}")).containsExactly("TOP");
        // 표준 위치가 비어 있으면 값이 있는 다른 자리를 쓴다
        assertThat(groups("{'plugins':{'jwt-auth':{'auth_groups':[],'groups':['X']}}}")).containsExactly("X");
        assertThat(groups("{'plugins':{'jwt-auth':{'auth_groups':[]}}}")).isEmpty();
        assertThat(groups("{'username':'none'}")).isEmpty();
    }

    @Test
    @DisplayName("CSV 문자열(콤마·세미콜론·공백 구분)과 숫자 배열도 그룹 목록으로 읽는다")
    void parsesCsvAndNumbers() throws Exception {
        assertThat(groups("{'plugins':{'jwt-auth':{'auth_groups':'PLM, DESIGN;QA  X'}}}"))
                .containsExactly("PLM", "DESIGN", "QA", "X");
        assertThat(groups("{'plugins':{'jwt-auth':{'auth_groups':[10, ' 20 ', '', null]}}}"))
                .containsExactly("10", "20");
    }

    @Test
    @DisplayName("담당자는 labels 의 name{n}/dept{n} 을 숫자 순으로 묶는다 (name10 이 name2 뒤)")
    void contactsInNumericOrder() throws Exception {
        JsonNode v = json("{'labels':{'name1':'김','dept1':'A','name10':'최','dept10':'C','name2':'한','dept2':'B',"
                + "'dept3':'D만','name01':'무시','name0':'무시','team':'무시','name4':'  '}}");

        assertThat(ConsumerMapper.contactsOf(v)).containsExactly(
                new ConsumerSummary.Contact("김", "A"),
                new ConsumerSummary.Contact("한", "B"),
                new ConsumerSummary.Contact("", "D만"),
                new ConsumerSummary.Contact("최", "C"));
    }

    @Test
    @DisplayName("요약에는 username·desc·그룹·담당자·플러그인 여부·수정시각만 담는다")
    void summary() throws Exception {
        ConsumerSummary s = ConsumerMapper.toSummary(json("{'username':'u1','desc':'설명',"
                + "'plugins':{'jwt-auth':{'key':'k','secret':'s','auth_groups':['G']},'shi-personal-auth':{'secret':'p'}},"
                + "'labels':{'name1':'홍길동','dept1':'개발'},'create_time':100,'update_time':200}"));

        assertThat(s.username()).isEqualTo("u1");
        assertThat(s.desc()).isEqualTo("설명");
        assertThat(s.groups()).containsExactly("G");
        assertThat(s.contacts()).containsExactly(new ConsumerSummary.Contact("홍길동", "개발"));
        assertThat(s.hasJwtAuth()).isTrue();
        assertThat(s.hasPersonalAuth()).isTrue();
        assertThat(s.updateTime()).isEqualTo(200L);

        ConsumerSummary noUpdate = ConsumerMapper.toSummary(json("{'username':'u2','create_time':100}"));
        assertThat(noUpdate.updateTime()).isEqualTo(100L);
        assertThat(noUpdate.desc()).isEmpty();
        assertThat(noUpdate.hasJwtAuth()).isFalse();
        assertThat(ConsumerMapper.toSummary(json("{'username':'u3'}")).updateTime()).isNull();
    }

    @Test
    @DisplayName("직렬화한 응답에 secret·key·플러그인 원본이 들어가지 않는다")
    void serializedSummaryHasNoCredentials() throws Exception {
        ConsumerSummary s = ConsumerMapper.toSummary(json("{'username':'u1',"
                + "'plugins':{'jwt-auth':{'key':'JWT-KEY-VALUE','secret':'JWT-SECRET-VALUE','auth_groups':['G']},"
                + "'shi-personal-auth':{'secret':'PERSONAL-SECRET-VALUE'},'key-auth':{'key':'KEYAUTH-VALUE'}}}"));

        String out = mapper.writeValueAsString(List.of(s));

        assertThat(out).doesNotContain("JWT-KEY-VALUE", "JWT-SECRET-VALUE", "PERSONAL-SECRET-VALUE", "KEYAUTH-VALUE",
                "secret", "plugins", "raw");
    }

    @Test
    @DisplayName("게이트웨이 주소 정규화: 스킴 보충, 끝의 / 와 /apisix/admin 흡수")
    void adminBase() {
        assertThat(HttpApisixGateway.adminBase("http://10.0.0.1:9080")).isEqualTo("http://10.0.0.1:9080/apisix/admin");
        assertThat(HttpApisixGateway.adminBase(" http://10.0.0.1:9080/ ")).isEqualTo("http://10.0.0.1:9080/apisix/admin");
        assertThat(HttpApisixGateway.adminBase("http://h/apisix/admin/")).isEqualTo("http://h/apisix/admin");
        assertThat(HttpApisixGateway.adminBase("gw.example.com")).isEqualTo("https://gw.example.com/apisix/admin");
        assertThat(HttpApisixGateway.serverVersion("APISIX/3.9.1")).isEqualTo("3.9.1");
        assertThat(HttpApisixGateway.serverVersion("nginx")).isNull();
        assertThat(HttpApisixGateway.serverVersion(null)).isNull();
    }

    private List<String> groups(String s) throws Exception {
        return ConsumerMapper.findGroups(json(s), ConsumerMapper.CONSUMER_AUTH_PLUGIN, ConsumerMapper.CONSUMER_GROUPS_KEY);
    }
}
