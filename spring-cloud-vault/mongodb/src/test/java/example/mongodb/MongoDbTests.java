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

import example.VaultContainers;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Network;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mongodb.MongoDBContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.*;

/**
 * Integration tests for {@link MongoDbApplication}.
 *
 * @author Mark Paluch
 */
@SpringBootTest
@Testcontainers
class MongoDbTests {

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
		it.withInitCommand("write database/roles/my-mongo-role db_name=docker-mongo default_ttl=1h " +
				"creation_statements='{\"db\":\"admin\",\"roles\":[{\"role\":\"readWrite\",\"db\":\"test\"}]}'");
		it.withNetwork(Network.SHARED);
	});

	@Autowired
	MongoTemplate template;


	@DynamicPropertySource
	static void registerProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.mongodb.uri", () -> mongoContainer.getConnectionString() + "/test");
	}

	@Test
	void shouldConnectWithVaultCredentials() {
		assertThat(getCurrentUser(template)).startsWith("v-");
	}

	static String getCurrentUser(MongoTemplate template) {

		Document status = template.executeCommand(new Document("connectionStatus", 1));
		return status.get("authInfo", Document.class).getList("authenticatedUsers", Document.class).get(0)
				.getString("user");
	}

}
