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
package example.helloworld;

import example.TestSettings;
import example.VaultContainers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.vault.client.VaultEndpoint;
import org.springframework.vault.core.lease.ManagedSecret;

import static org.assertj.core.api.Assertions.*;

/**
 * Using {@link ManagedSecret}s.
 *
 * @author Mark Paluch
 */
@ContextConfiguration(classes = ManagedSecretTests.Config.class)
@ExtendWith(SpringExtension.class)
@Testcontainers
public class ManagedSecretTests {

	static final Logger log = LoggerFactory.getLogger(ManagedSecretTests.class);

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {
		it.withInitCommand("kv put secret/managed-secret hello=World");
	});

	@Configuration
	static class Config extends VaultTestConfiguration {

		String key;

		@Override
		public VaultEndpoint vaultEndpoint() {
			return TestSettings.endpoint(vaultContainer);
		}

		@Bean
		ManagedSecret managedSecret() {
			return ManagedSecret.rotating("secret/managed-secret", it -> {
				this.key = it.getRequiredString("hello");
			}, e -> log.error("Managed Secret failure: {}", e.getMessage(), e));
		}

	}

	@Autowired
	Config config;

	@Test
	public void shouldConsumeManagedSecret() {
		assertThat(config.key).isEqualTo("World");
	}

}
