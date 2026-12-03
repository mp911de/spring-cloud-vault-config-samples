/*
 * Copyright 2017-2018 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package example.propertysource;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import javax.net.ServerSocketFactory;

import example.TestSettings;
import example.VaultContainers;
import example.encryption.VaultTransitOperationsIntegrationTest;
import example.helloworld.VaultTestConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.vault.annotation.VaultPropertySource;
import org.springframework.vault.client.VaultEndpoint;

import static org.assertj.core.api.Assertions.*;
import static org.assertj.core.api.Assumptions.*;

/**
 * Integration test using {@link VaultPropertySource} to connect MySQL with
 * generated credentials.
 *
 * @author Mark Paluch
 */
@ContextConfiguration
@ExtendWith(SpringExtension.class)
public class MySqlPropertySourceApplicationTests {

	static final Logger log = LoggerFactory.getLogger(MySqlPropertySourceApplicationTests.class);

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {
		it.withInitCommand("secrets enable mysql");
	});

	@ComponentScan
	@VaultPropertySource(value = "mysql/creds/readonly", propertyNamePrefix = "database.")
	static class Config extends VaultTestConfiguration {

		@Override
		public VaultEndpoint vaultEndpoint() {
			return TestSettings.endpoint(vaultContainer);
		}

	}

	@Autowired
	DatabaseConfiguration databaseConfiguration;

	@BeforeAll
	public static void beforeClass() {

		// If empty, then a MySQL process is listening.
		assumeThat(isPortAvailable(3306)).isFalse();
	}

	static boolean isPortAvailable(int port) {
		try {
			ServerSocket serverSocket = ServerSocketFactory.getDefault()
					.createServerSocket(port, 1, InetAddress.getByName("localhost"));
			serverSocket.close();
			return true;
		} catch (Exception ex) {
			return false;
		}
	}

	@Test
	public void shouldProvideConfigurationThroughBean() throws SQLException {

		Connection connection = DriverManager.getConnection(
				"jdbc:mysql://localhost?useSSL=false",
				databaseConfiguration.getUsername(), databaseConfiguration.getPassword());
		Statement statement = connection.createStatement();

		ResultSet resultSet = statement.executeQuery("SELECT CURRENT_USER();");

		assertThat(resultSet.next()).isTrue();
		log.info("Database user: Config({}), Reported by MySQL({})",
				databaseConfiguration.getUsername(), resultSet.getString(1));

		resultSet.close();
		statement.close();
		connection.close();
	}

	@Component
	static class DatabaseConfiguration {

		@Value("${database.username}")
		String username;

		@Value("${database.password}")
		String password;

		public String getUsername() {
			return username;
		}

		public String getPassword() {
			return password;
		}

	}

}
