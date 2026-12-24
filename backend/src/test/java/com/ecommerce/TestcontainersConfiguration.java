package com.ecommerce;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 測試時用 Testcontainers 起用完即丟的 Postgres 和 Valkey（Redis），不會碰到本機 docker compose 的資料。
 * 版本跟 compose.yaml 保持一致。
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer("postgres:18-alpine");
	}

	/**
	 * 登入 session 存在這裡（#40）。GenericContainer 是「任何 Docker 映像檔」的通用容器；
	 * Spring Boot 看映像檔名稱認不出是 Redis，所以用 name = "redis" 明確告訴它，它就會自動設定好連線。
	 */
	@Bean
	@ServiceConnection(name = "redis")
	GenericContainer<?> redisContainer() {
		return new GenericContainer<>("valkey/valkey:8-alpine").withExposedPorts(6379);
	}

}
