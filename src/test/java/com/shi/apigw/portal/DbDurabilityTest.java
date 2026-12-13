package com.shi.apigw.portal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

/**
 * 서버(Docker) 배포에서 DB 가 휘발되지 않는지.
 *
 * <ul>
 *   <li>server 프로필의 DB 는 /app/data 의 H2 파일이고, 커밋을 바로 디스크에 쓴다 (WRITE_DELAY=0)</li>
 *   <li>그 설정 그대로, 저장 직후 JVM 이 강제로 죽어도(종료 훅 없이 halt = kill -9 · OOM · 정전) 다시 열면 남아 있다</li>
 *   <li>docker-compose 는 호스트 폴더를 /app/data 에 붙이고, 한 노드에 1개만 띄우고, 종료 대기 시간을 준다</li>
 * </ul>
 */
class DbDurabilityTest {

    static String serverUrl() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application-server.yml"));
        Properties p = yaml.getObject();
        return p.getProperty("spring.datasource.url");
    }

    @Test
    @DisplayName("server 프로필: /app/data 의 H2 파일 DB, 커밋 즉시 기록(WRITE_DELAY=0), Spring 이 닫음(DB_CLOSE_ON_EXIT=FALSE)")
    void serverProfileUrl() {
        assertThat(serverUrl()).startsWith("jdbc:h2:file:/app/data/portal;")
                .contains("WRITE_DELAY=0").contains("DB_CLOSE_ON_EXIT=FALSE");
    }

    @Test
    @DisplayName("저장 직후 JVM 이 강제 종료돼도(halt) 다시 열면 데이터가 남는다 — server 프로필 설정 그대로")
    void survivesHardKill(@TempDir Path dir) throws Exception {
        String url = serverUrl().replace("/app/data/portal", dir.toString().replace('\\', '/') + "/portal");
        Process p = new ProcessBuilder(javaBin(), "-cp", System.getProperty("java.class.path"),
                H2CrashProbe.class.getName(), url)
                .redirectErrorStream(true)
                .start();
        assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(p.exitValue()).as(out).isEqualTo(H2CrashProbe.HALTED);

        try (Connection c = DriverManager.getConnection(url, "sa", "");
             Statement s = c.createStatement();
             ResultSet rs = s.executeQuery("select count(*) from probe")) {
            rs.next();
            assertThat(rs.getInt(1)).isEqualTo(H2CrashProbe.ROWS);
        }
    }

    @Test
    @DisplayName("docker-compose: 호스트 폴더를 /app/data 에 마운트, 1개 · 노드 고정, stop_grace_period")
    void composeKeepsData() throws Exception {
        String compose = Files.readString(Path.of("deploy", "docker-compose.yml"), StandardCharsets.UTF_8);
        assertThat(compose).contains("- ${PORTAL_HOME}/data:/app/data")
                .contains("replicas: 1")
                .contains("node.hostname == ${PORTAL_NODE}")
                .contains("order: stop-first")
                .contains("stop_grace_period: 40s");
        List<String> start = Files.readAllLines(Path.of("deploy", "start.sh"), StandardCharsets.UTF_8);
        assertThat(start).anyMatch(l -> l.contains("PORTAL_NODE") && l.contains("this_node"));
    }

    private static String javaBin() {
        return System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
    }

    /** 별도 JVM: 저장하고 커밋한 직후 종료 훅 없이 죽는다 */
    public static final class H2CrashProbe {
        static final int ROWS = 25;
        static final int HALTED = 77;

        public static void main(String[] args) throws Exception {
            Connection c = DriverManager.getConnection(args[0], "sa", "");
            try (Statement s = c.createStatement()) {
                s.execute("create table probe (id int primary key, v varchar(50))");
            }
            for (int i = 0; i < ROWS; i++) {
                try (Statement s = c.createStatement()) {
                    s.executeUpdate("insert into probe values (" + i + ", 'row " + i + "')"); // 자동 커밋
                }
            }
            Runtime.getRuntime().halt(HALTED); // 커넥션을 닫지 않고, 종료 훅도 돌리지 않고 끝 (kill -9 와 같다)
        }
    }
}
