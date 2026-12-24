package com.kbo.crawlerapi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@EnabledIfEnvironmentVariable(named = "KBO_LOOKUP_TEST_DATABASE_URL", matches = "jdbc:postgresql://127\\.0\\.0\\.1:.*")
class AttendanceGameLookupTest {

    @Test
    void resolvesByUuidThenPublicIdThenProviderId() throws Exception {
        String url = System.getenv("KBO_LOOKUP_TEST_DATABASE_URL");
        String schema = "lookup_test_" + UUID.randomUUID().toString().replace("-", "");
        JdbcTemplate admin = new JdbcTemplate(new DriverManagerDataSource(url, "codex", ""));
        admin.execute("CREATE SCHEMA " + schema);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(url + "?currentSchema=" + schema, "codex", ""));
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V1__init_core_schema.sql")));
            jdbc.execute(Files.readString(Path.of("src/main/resources/db/migration/V43__add_provider_game_id_lookup_index.sql"))
                    .replace("${appSchema}", schema));
            UUID team = UUID.randomUUID();
            jdbc.update("INSERT INTO teams (id, team_code, name, short_name) VALUES (?, 'lg', 'LG', 'LG')", team);
            UUID byUuid = insertGame(jdbc, team, "public-1", "provider-1");
            UUID byPublic = insertGame(jdbc, team, "shared", "provider-2");
            UUID byProvider = insertGame(jdbc, team, "public-3", "shared");
            // 다른 경기의 UUID 문자열을 공개 ID로 쓰는 경우에도 UUID 일치가 우선한다.
            insertGame(jdbc, team, byUuid.toString(), "provider-4");
            var repository = new AttendanceRepository(jdbc);

            assertThat(repository.resolveGameId(byUuid.toString())).contains(byUuid);
            assertThat(repository.resolveGameId("shared")).contains(byPublic);
            assertThat(repository.resolveGameId("public-3")).contains(byProvider);
            assertThat(repository.resolveGameId("provider-2")).contains(byPublic);
            assertThat(repository.resolveGameId("missing")).isEmpty();
            assertThat(repository.resolveGameId(UUID.randomUUID().toString())).isEmpty();
        } finally {
            admin.execute("DROP SCHEMA " + schema + " CASCADE");
        }
    }

    private UUID insertGame(JdbcTemplate jdbc, UUID team, String publicId, String providerId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO games (id, public_game_id, provider, provider_game_id, game_date, home_team_id, away_team_id) "
                + "VALUES (?, ?, 'kbo', ?, DATE '2026-04-10', ?, ?)", id, publicId, providerId, team, team);
        return id;
    }
}
