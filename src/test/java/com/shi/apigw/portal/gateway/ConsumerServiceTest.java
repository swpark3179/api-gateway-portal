package com.shi.apigw.portal.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConsumerServiceTest {

    static class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-19T00:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }

    final ObjectMapper mapper = new ObjectMapper();
    final AtomicInteger calls = new AtomicInteger();
    final MutableClock clock = new MutableClock();

    /** 읽기만 하는 가짜 게이트웨이 (람다로 바꿔 끼운다) */
    interface Getter {
        ApisixGateway.Response get(GatewayEnv env, String path);
    }

    Getter gateway = (env, path) -> {
        calls.incrementAndGet();
        try {
            return new ApisixGateway.Response(mapper.readTree(
                    "{\"list\":[{\"value\":{\"username\":\"" + env.key() + "-" + calls.get() + "\"}}]}"), "3.9.1");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    };

    ConsumerService service() {
        ApisixGateway g = new ApisixGateway() {
            @Override
            public Response get(GatewayEnv env, String path) {
                return gateway.get(env, path);
            }

            @Override
            public Response put(GatewayEnv env, String path, com.fasterxml.jackson.databind.JsonNode body) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Response post(GatewayEnv env, String path, com.fasterxml.jackson.databind.JsonNode body) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void delete(GatewayEnv env, String path) {
                throw new UnsupportedOperationException();
            }

            @Override
            public ControlResponse control(GatewayEnv env, String path) {
                throw new UnsupportedOperationException();
            }
        };
        return new ConsumerService(g, Duration.ofSeconds(30), Duration.ofSeconds(5), clock);
    }

    @Test
    @DisplayName("TTL 안에서는 캐시를 쓰고, 지나면 다시 조회한다. 환경별로 따로 캐시한다")
    void cachesPerEnvWithinTtl() {
        ConsumerService s = service();

        assertThat(s.list(GatewayEnv.DEV, false).items().get(0).username()).isEqualTo("dev-1");
        clock.advance(Duration.ofSeconds(29));
        assertThat(s.list(GatewayEnv.DEV, false).items().get(0).username()).isEqualTo("dev-1");
        assertThat(s.list(GatewayEnv.PROD, false).items().get(0).username()).isEqualTo("prod-2");
        clock.advance(Duration.ofSeconds(2));
        assertThat(s.list(GatewayEnv.DEV, false).items().get(0).username()).isEqualTo("dev-3");
        assertThat(s.list(GatewayEnv.DEV, false).gatewayVersion()).isEqualTo("3.9.1");
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("새로고침은 캐시를 우회하지만 최소 간격(5초) 안에서는 캐시를 돌려준다")
    void refreshHonoursMinimumInterval() {
        ConsumerService s = service();
        s.list(GatewayEnv.DEV, false);

        clock.advance(Duration.ofSeconds(3));
        assertThat(s.list(GatewayEnv.DEV, true).items().get(0).username()).isEqualTo("dev-1");
        clock.advance(Duration.ofSeconds(3));
        assertThat(s.list(GatewayEnv.DEV, true).items().get(0).username()).isEqualTo("dev-2");
    }

    @Test
    @DisplayName("실패는 캐시하지 않는다")
    void failuresAreNotCached() {
        ConsumerService s = service();
        Getter ok = gateway;
        gateway = (env, path) -> {
            throw new GatewayException(GatewayException.Kind.GATEWAY_UNREACHABLE, env, "down");
        };
        assertThatThrownBy(() -> s.list(GatewayEnv.DEV, false)).isInstanceOf(GatewayException.class);

        gateway = ok;
        assertThat(s.list(GatewayEnv.DEV, false).items()).hasSize(1);
    }
}
