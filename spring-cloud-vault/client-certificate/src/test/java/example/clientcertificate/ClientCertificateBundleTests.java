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
package example.clientcertificate;

import example.VaultContainers;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.*;

/**
 * Client certificate authentication using a Vault-managed SSL bundle for the
 * auto-configured {@link RestClient}.
 *
 * @author Mark Paluch
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.cloud.vault.ssl.bundle.client-cert.role-name=client",
		"spring.cloud.vault.ssl.bundle.client-cert.common-name=my-mtls.client.local",
		"spring.http.clients.ssl.bundle=client-cert" })
@ContextConfiguration(classes = ClientCertificateApplication.class)
@Testcontainers
class ClientCertificateBundleTests {

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {
		it.withInitCommand("secrets enable pki");
		it.withInitCommand(
				"write pki/root/generate/internal common_name=integration-test");
		it.withInitCommand(
				"write pki/roles/server allow_localhost=true client_flag=false max_ttl=72h");
		it.withInitCommand(
				"write pki/roles/client allowed_domains=client.local allow_subdomains=true server_flag=false max_ttl=1h");
	});

	@Autowired
	RestClient.Builder clientBuilder;

	@LocalServerPort
	int port;

	@Test
	void shouldAuthenticateWithConfiguredClientCertificate() {

		String body = clientBuilder.build().get().uri("https://localhost:" + port)
				.retrieve().body(String.class);

		assertThat(body).isEqualTo("Hello, my-mtls.client.local");
	}

}
