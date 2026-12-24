package com.kbo.crawlerapi.config;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 빈 DB에서 처음부터 마이그레이션할 때 운영 DB에는 수동으로 만들어져 있던 객체를 채웁니다.
 * <ul>
 *   <li>V11 이전: Supabase가 제공하는 anon, authenticated 역할(GRANT 대상)</li>
 *   <li>V25 이전: 어떤 마이그레이션도 만들지 않는 games.official_provider_game_id 컬럼(V25 뷰가 참조)</li>
 * </ul>
 * 해당 버전이 실제로 실행될 때만 동작하고, 객체가 이미 있으면 아무것도 바꾸지 않습니다.
 * 이미 적용된 마이그레이션 파일을 고치면 체크섬이 바뀌어 운영 기동이 실패하므로 콜백으로 보완합니다.
 */
@Component
public class FreshDatabaseMigrationCallback implements Callback {

    private static final Logger log = LoggerFactory.getLogger(FreshDatabaseMigrationCallback.class);

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_EACH_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return true;
    }

    @Override
    public void handle(Event event, Context context) {
        MigrationInfo migration = context.getMigrationInfo();
        if (migration == null || migration.getVersion() == null) {
            return;
        }
        String version = migration.getVersion().getVersion();
        try {
            Connection connection = context.getConnection();
            if ("11".equals(version)) {
                createRoleIfMissing(connection, "anon");
                createRoleIfMissing(connection, "authenticated");
            } else if ("25".equals(version)) {
                addOfficialProviderGameIdIfMissing(connection, context.getConfiguration().getDefaultSchema());
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to prepare fresh database before V" + version, exception);
        }
    }

    @Override
    public String getCallbackName() {
        return "freshDatabaseMigration";
    }

    private void createRoleIfMissing(Connection connection, String role) throws SQLException {
        if (exists(connection, "SELECT 1 FROM pg_roles WHERE rolname = ?", role)) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE ROLE " + role + " NOLOGIN");
        }
        log.info("[Flyway] created missing role for fresh database role={}", role);
    }

    private void addOfficialProviderGameIdIfMissing(Connection connection, String schema) throws SQLException {
        if (schema == null || !schema.matches("[a-z_][a-z0-9_]*")) {
            throw new IllegalStateException("Unexpected Flyway default schema: " + schema);
        }
        if (exists(connection, """
                SELECT 1 FROM information_schema.columns
                WHERE table_schema = ? AND table_name = 'games' AND column_name = 'official_provider_game_id'
                """, schema)) {
            return;
        }
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE " + schema + ".games ADD COLUMN official_provider_game_id TEXT");
        }
        log.info("[Flyway] added missing games.official_provider_game_id for fresh database schema={}", schema);
    }

    private boolean exists(Connection connection, String sql, String parameter) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, parameter);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next();
            }
        }
    }
}
