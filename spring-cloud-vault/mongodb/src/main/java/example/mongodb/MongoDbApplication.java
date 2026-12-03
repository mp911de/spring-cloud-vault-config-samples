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

import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import jakarta.annotation.PostConstruct;
import org.bson.Document;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.mongodb.autoconfigure.MongoClientSettingsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.vault.core.lease.SecretLeaseContainer;
import org.springframework.vault.core.lease.domain.RequestedSecret;

/**
 * Sample Application using Spring Cloud Vault with Token authentication. Vault
 * issues rotating MongoDB credentials that are applied to a {@link MongoClient}
 * through {@link MongoClientProxyFactory}.
 *
 * @author Mark Paluch
 */
@SpringBootApplication
public class MongoDbApplication {

	@Autowired
	MongoTemplate mongoTemplate;

	public static void main(String[] args) {
		SpringApplication.run(MongoDbApplication.class, args);
	}

	@Bean
	static MongoClient mongoClient(MongoClientSettings settings,
			ObjectProvider<MongoClientSettingsBuilderCustomizer> customizers, SecretLeaseContainer leaseContainer) {

		MongoClientSettings.Builder builder = MongoClientSettings.builder(settings);
		customizers.orderedStream().forEach(customizer -> customizer.customize(builder));

		return new MongoClientProxyFactory(builder.build()).leaseContainer(leaseContainer)
				.build(RequestedSecret.rotating("database/creds/my-mongo-role"));
	}

	@PostConstruct
	private void postConstruct() {

		System.out.println("##########################");

		Document status = mongoTemplate.executeCommand(new Document("connectionStatus", 1));
		System.out.println("Connection works with User: "
				+ status.get("authInfo", Document.class).getList("authenticatedUsers", Document.class).get(0)
						.getString("user"));

		System.out.println("##########################");
	}

}
