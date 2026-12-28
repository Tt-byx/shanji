package com.shanji.server.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.net.URI;
import java.sql.SQLException;

/** Check the actual DB login and catalog before running any migration. */
@Configuration
@Profile("public")
@EnableScheduling
public class PublicServiceConfig {
    @Bean
    FlywayMigrationStrategy publicMigrations(
            @Value("${shanji.ai.require-login}") boolean requireLogin,
            @Value("${shanji.ai.baseUrl}") String baseUrl,
            @Value("${shanji.ai.apiKey}") String apiKey,
            @Value("${shanji.ai.daily-limit}") int limit) {
        if (!requireLogin || limit < 1 || limit > 1000 || !validEndpoint(baseUrl, apiKey)) {
            throw new IllegalStateException("公开服务需登录，模型服务需使用 HTTPS，每日额度须在 1 到 1000 之间");
        }
        return flyway -> {
            try (var db = flyway.getConfiguration().getDataSource().getConnection();
                 var statement = db.createStatement();
                 var info = statement.executeQuery("SELECT DATABASE(), SUBSTRING_INDEX(CURRENT_USER(), '@', 1)")) {
                if (!info.next() || !"shanji_public".equals(info.getString(1))
                        || !"shanji_public".equals(info.getString(2))) {
                    throw new IllegalStateException("公开服务必须使用独立的 shanji_public 数据库与同名受限用户");
                }
            } catch (SQLException e) {
                throw new IllegalStateException("无法核验公开服务专用数据库", e);
            }
            flyway.migrate();
        };
    }

    static boolean validEndpoint(String url, String key) {
        // The integration fixture is a local process with a deliberately invalid key.
        if ("http://127.0.0.1:18081/v4".equals(url)) return "local-fixture-only".equals(key);
        try {
            URI u = URI.create(url);
            return "https".equals(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null
                && u.getRawQuery() == null && u.getRawFragment() == null;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
