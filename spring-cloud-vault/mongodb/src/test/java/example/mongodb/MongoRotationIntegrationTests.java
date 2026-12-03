/*
 * Copyright 2026 the original author or authors.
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
package example.mongodb;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import example.TestSettings;
import example.VaultContainers;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.vault.VaultContainer;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.SimpleMongoClientDatabaseFactory;
import org.springframework.vault.client.VaultClient;
import org.springframework.vault.core.VaultTemplate;
import org.springframework.vault.core.lease.SecretLeaseContainer;
import org.springframework.vault.core.lease.domain.RequestedSecret;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.*;

/**
 * Integration tests rotating MongoDB credentials obtained from Vault's database
 * secrets engine through {@link MongoClientProxyFactory}.
 *
 * @author Mark Paluch
 */
@Testcontainers
class MongoRotationIntegrationTests {

	@Container
	static MongoDBContainer mongoContainer = new MongoDBContainer(DockerImageName.parse("mongo:8"))
			.withNetwork(Network.SHARED)
			.withNetworkAliases("mongo")
			.withEnv("MONGO_INITDB_ROOT_USERNAME", "root")
			.withEnv("MONGO_INITDB_ROOT_PASSWORD", "my-secret-pw");

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {

		mongoContainer.start();
		it.withReuse(false);
		it.withInitCommand("secrets enable database");
		it.withInitCommand(
				"write database/config/docker-mongo plugin_name=mongodb-database-plugin allowed_roles=my-mongo-role " +
						"connection_url=\"mongodb://{{username}}:{{password}}@mongo:27017/admin\" username=root password=my-secret-pw");
		it.withInitCommand("write database/roles/my-mongo-role db_name=docker-mongo default_ttl=20s max_ttl=20s " +
				"creation_statements='{\"db\":\"admin\",\"roles\":[{\"role\":\"readWrite\",\"db\":\"test\"}]}'");
		it.withNetwork(Network.SHARED);
	});

	SecretLeaseContainer leaseContainer;

	MongoClient client;

	MongoTemplate template;

	@BeforeEach
	void setUp() {

		VaultTemplate vaultTemplate = new VaultTemplate(VaultClient.create(TestSettings.endpoint(vaultContainer)),
				TestSettings.authentication());

		leaseContainer = new SecretLeaseContainer(vaultTemplate);
		leaseContainer.setMinRenewal(Duration.ofSeconds(1));
		leaseContainer.setExpiryThreshold(Duration.ofSeconds(10));
		leaseContainer.afterPropertiesSet();
		leaseContainer.start();

		MongoClientSettings settings = MongoClientSettings.builder()
				.applyConnectionString(new ConnectionString(mongoContainer.getConnectionString()))
				.build();

		client = new MongoClientProxyFactory(settings).leaseContainer(leaseContainer)
				.build(RequestedSecret.rotating("database/creds/my-mongo-role"));
		template = new MongoTemplate(new SimpleMongoClientDatabaseFactory(client, "test"));
	}

	@AfterEach
	void tearDown() throws Exception {
		client.close();
		leaseContainer.destroy();
	}

	@Test
	void shouldRotateCredentials() {

		Set<String> users = new LinkedHashSet<>();

		await().atMost(Duration.ofSeconds(45)).pollInterval(Duration.ofSeconds(1)).until(() -> {
			users.add(getCurrentUser(template));
			return users.size() >= 2;
		});
	}

	static String getCurrentUser(MongoTemplate template) {

		Document status = template.executeCommand(new Document("connectionStatus", 1));
		return status.get("authInfo", Document.class).getList("authenticatedUsers", Document.class).get(0)
				.getString("user");
	}

}
