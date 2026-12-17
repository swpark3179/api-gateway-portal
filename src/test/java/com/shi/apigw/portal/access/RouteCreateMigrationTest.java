package com.shi.apigw.portal.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V5: ROUTE_WRITE(등록·수정)을 가진 사용자·역할그룹은 ROUTE_CREATE(등록)도 받는다 — 할 수 있던 일이 바뀌지 않게 */
class RouteCreateMigrationTest {

    @Test
    @DisplayName("V5 마이그레이션: ROUTE_WRITE 행마다 같은 대상·환경의 ROUTE_CREATE 를 만든다 (이미 있으면 그대로, 다른 권한은 건드리지 않음)")
    void copiesRouteWriteToRouteCreate(@TempDir Path dir) throws Exception {
        String url = "jdbc:h2:file:" + dir.toString().replace('\\', '/') + "/m";
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").target("4").load().migrate();
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            s.execute("insert into portal_user (id, login_id, created_at, created_by) values (1, 'a', current_timestamp, 't')");
            s.execute("insert into portal_user (id, login_id, created_at, created_by) values (2, 'b', current_timestamp, 't')");
            s.execute("insert into role_group (id, name, created_at, created_by, updated_at, updated_by)"
                    + " values (10, 'g', current_timestamp, 't', current_timestamp, 't')");
            s.execute("insert into user_permission values (1, 'ROUTE_WRITE', 'dev', current_timestamp, 'admin1')");
            s.execute("insert into user_permission values (1, 'ROUTE_WRITE', 'prod', current_timestamp, 'admin1')");
            s.execute("insert into user_permission values (2, 'ROUTE_WRITE', 'dev', current_timestamp, 'admin1')");
            s.execute("insert into user_permission values (2, 'ROUTE_CREATE', 'dev', current_timestamp, 'admin2')"); // 이미 있음
            s.execute("insert into user_permission values (2, 'ROUTE_VIEW', 'prod', current_timestamp, 'admin1')");
            s.execute("insert into group_permission values (10, 'ROUTE_WRITE', 'prod', current_timestamp, 'admin1')");
        }
        Flyway.configure().dataSource(url, "sa", "").locations("classpath:db/migration").load().migrate();
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            assertThat(rows(s, "select user_id, env, granted_by from user_permission where permission_code = 'ROUTE_CREATE' order by user_id, env"))
                    .containsExactly("1 dev admin1", "1 prod admin1", "2 dev admin2");
            assertThat(rows(s, "select group_id, env from group_permission where permission_code = 'ROUTE_CREATE'"))
                    .containsExactly("10 prod");
            assertThat(rows(s, "select count(*) from user_permission where permission_code = 'ROUTE_WRITE'")).containsExactly("3");
            // V6 의 llm-wiki 테이블도 만들어진다
            assertThat(rows(s, "select count(*) from wiki_page")).containsExactly("0");
        }
    }

    private static List<String> rows(Statement s, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (ResultSet r = s.executeQuery(sql)) {
            int n = r.getMetaData().getColumnCount();
            while (r.next()) {
                List<String> cols = new ArrayList<>();
                for (int i = 1; i <= n; i++) {
                    cols.add(r.getString(i));
                }
                out.add(String.join(" ", cols));
            }
        }
        return out;
    }
}
