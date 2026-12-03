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

import javax.net.ssl.SSLException;

import example.VaultContainers;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslStoreBundle;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.vault.core.VaultOperations;
import org.springframework.vault.support.CertificateBundle;
import org.springframework.vault.support.VaultCertificateRequest;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.*;

/**
 * Client certificate authentication using Vault PKI as trust anchor. Clients obtain their
 * certificate with a token that is limited by the {@code my-mtls-client} policy.
 *
 * @author Mark Paluch
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ContextConfiguration(classes = ClientCertificateApplication.class)
@Testcontainers
class ClientCertificateTests {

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
	VaultOperations operations;

	@LocalServerPort
	int port;

	@Test
	void shouldAuthenticateWithClientCertificate() {

		CertificateBundle certificate = issueCertificate(operations,
				"my-mtls.client.local");
		SslStoreBundle stores = getSslStoreBundle(certificate);

		RestClient client = createRestClient(SslBundle.of(stores));

		String body = client.get().uri("https://localhost:" + port).retrieve()
				.body(String.class);

		assertThat(body).isEqualTo("Hello, my-mtls.client.local");
	}

	@Test
	void serverShouldRejectMissingClientCertificate() {

		CertificateBundle certificate = issueCertificate(operations,
				"my-mtls.client.local");
		SslBundle trustOnly = SslBundle
				.of(SslStoreBundle.of(null, null, certificate.createTrustStore(true)));

		assertThatExceptionOfType(ResourceAccessException.class)
				.isThrownBy(() -> createRestClient(trustOnly).get()
						.uri("https://localhost:" + port).retrieve().toBodilessEntity())
				.withRootCauseInstanceOf(SSLException.class);
	}

	@Test
	void serverShouldRejectUnknownClient() {

		CertificateBundle certificate = issueCertificate(operations,
				"billing.client.local");
		SslStoreBundle stores = getSslStoreBundle(certificate);

		RestClient client = createRestClient(SslBundle.of(stores));

		assertThatExceptionOfType(HttpClientErrorException.Forbidden.class)
				.isThrownBy(() -> client.get().uri("https://localhost:" + port).retrieve()
						.toBodilessEntity());
	}

	static CertificateBundle issueCertificate(VaultOperations vault, String commonName) {
		return vault.opsForPki()
				.issueCertificate("client", VaultCertificateRequest.create(commonName))
				.getRequiredData();
	}

	static RestClient createRestClient(SslBundle sslBundle) {
		return RestClient.builder().requestFactory(ClientHttpRequestFactoryBuilder
				.detect().build(HttpClientSettings.ofSslBundle(sslBundle))).build();
	}

	private static SslStoreBundle getSslStoreBundle(CertificateBundle certificate) {
		return SslStoreBundle.of(certificate.createKeyStore("client", true), "",
				certificate.createTrustStore(true));
	}

}
