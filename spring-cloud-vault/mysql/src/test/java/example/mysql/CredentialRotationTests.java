/*
 * Copyright 2016-2018 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package example.mysql;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfigMXBean;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import example.VaultContainers;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.containers.Network;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.vault.core.lease.ManagedSecret;
import org.springframework.vault.core.lease.SecretsRegistry;

import static org.assertj.core.api.Assertions.*;

/**
 * This integration test shows how to set up a custom credential rotation scheme
 * for databases using MySQL. Observe the {@code Current user: …} log lines for changing
 * user names.
 *
 * @author Mark Paluch
 */
@SpringBootTest
@Testcontainers
public class CredentialRotationTests {

	static final Logger log = LoggerFactory.getLogger(CredentialRotationTests.class);

	@Container
	static MySQLContainer mysqlContainer = new MySQLContainer(DockerImageName.parse("mysql"))
			.withNetwork(Network.SHARED)
			.withUsername("root")
			.withPassword("my-secret-pw")
			.withNetworkAliases("mysql")
			.withInitScript("privileges.sql");

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {

		mysqlContainer.start();
		it.withReuse(false);
		it.withInitCommand("secrets enable database");
		it.withInitCommand(
				"write database/config/docker-mysql plugin_name=mysql-database-plugin allowed_roles=my-mysql-role " +
						"connection_url=\"root:my-secret-pw@tcp(mysql:3306)/test\"");
		it.withInitCommand("write database/roles/my-mysql-role db_name=docker-mysql default_ttl=7s max_ttl=7s " +
				"creation_statements=\"CREATE USER '{{name}}'@'%' IDENTIFIED BY '{{password}}';GRANT SELECT ON *.* TO '{{name}}'@'%';\"");
		it.withInitCommand("read database/creds/my-mysql-role");
		it.withNetwork(Network.SHARED);
	});

	@DynamicPropertySource
	static void registerProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", mysqlContainer::getJdbcUrl);
	}

	@Autowired
	DataSource dataSource;

	@Test
	public void shouldConnectToMySql() throws Exception {

		for (int i = 0; i < 4; i++) {

			try (Connection connection = dataSource.getConnection();
					Statement statement = connection.createStatement()) {
				{
					try (ResultSet resultSet = statement
							.executeQuery("SELECT CURRENT_USER();")) {

						assertThat(resultSet.next()).isTrue();
						log.info("Current user: {}", resultSet.getString(1));
					}
				}
			}
			log.info("5s sleep…");
			Thread.sleep(5000);
		}
	}

	@TestConfiguration
	static class Config {

		/**
		 * Augmenting credentials for your data source while configuration properties
		 * supply the initial credentials:
		 * <p><pre>
		 * spring.cloud.vault.databases.mysql.enabled=true
		 * spring.cloud.vault.databases.mysql.role=my-mysql-role
		 * </pre>
		 */
		@Bean
		ManagedSecret mysqlCredentials(HikariDataSource dataSource) {

			ManagedSecret managedSecret = ManagedSecret.rotating("database/creds/my-mysql-role", secrets -> {

				log.info("Rotating credential for mysql-role…");
				secrets.as(ManagedSecret.UsernamePassword::from)
						.applyTo((username, password) -> {
							HikariConfigMXBean config = dataSource.getHikariConfigMXBean();
							config.setUsername(username);
							config.setPassword(password.toString());

							// soft-evict to evict any idle connection to not re-use credentials from the
							// same idle connection 🙃
							HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
							if (pool != null) {
								pool.softEvictConnections();
							}
						});
			}, throwable -> log.error("Credentials failure: {}", throwable.getMessage(), throwable));

			return managedSecret;
		}

		/**
		 * Alternative variant if you want configure the DataSource yourself and not use {@code spring.cloud.vault.databases.mysql} properties.
		 */
		// @Bean
		HikariDataSource dataSourceWithCredentials(DataSourceProperties properties, SecretsRegistry secretsRegistry) {

			HikariDataSource dataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();

			ManagedSecret managedSecret = ManagedSecret.rotating("database/creds/my-mysql-role", secrets -> {

				log.info("Credential for mysql-role…");
				secrets.as(ManagedSecret.UsernamePassword::from)
						.applyTo((username, password) -> {
							HikariConfigMXBean config = dataSource.getHikariConfigMXBean();
							config.setUsername(username);
							config.setPassword(password.toString());

							// soft-evict to evict any idle connection to not re-use credentials from the
							// same idle connection 🙃
							HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
							if (pool != null) {
								pool.softEvictConnections();
							}
						});
			}, throwable -> log.error("Credentials failure: {}", throwable.getMessage(), throwable));
			managedSecret.registerSecret(secretsRegistry);

			return dataSource;
		}

	}

}
