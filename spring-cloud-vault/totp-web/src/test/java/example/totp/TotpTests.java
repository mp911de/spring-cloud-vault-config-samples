/*
 * Copyright 2017-2018 the original author or authors.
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
package example.totp;

import java.util.Collections;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import example.VaultContainers;
import example.totp.TotpController.TotpKeyRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.vault.core.VaultOperations;
import org.springframework.vault.support.VaultResponse;

import static org.assertj.core.api.Assertions.*;

/**
 * Tests showing Vault's TOTP backend usage with key generation, code generation and code
 * verification.
 *
 * @author Mark Paluch
 */
@SpringBootTest
@Testcontainers
public class TotpTests {

	@Container
	static VaultContainer<?> vaultContainer = VaultContainers.create(it -> {
		it.withInitCommand("secrets enable totp");
	});

	private static final String keyId = TotpController.createKeyId("foo");

	@Autowired
	VaultOperations vaultOperations;

	String keyUrl;

	@BeforeEach
	public void before() {

		String version = vaultOperations.opsForSys().health().getVersion();

		assertThat(version)
				.describedAs("TOTP is only available for Vault 0.7.2 and newer")
				.isNotNull().isGreaterThan("0.7.1");

		TotpKeyRequest request = new TotpKeyRequest("foo", "Spring Vault TOTP Demo");

		VaultResponse key = vaultOperations.write(String.format("totp/keys/%s", keyId), request);
		keyUrl = (String) key.getRequiredData().get("url");
	}

	@Test
	public void shouldProvideScannableKey() throws WriterException {

		assertThat(keyUrl).startsWith("otpauth://totp/");

		System.out.println(toText(new QRCodeWriter().encode(keyUrl, BarcodeFormat.QR_CODE, 0, 0)));
	}

	@Test
	public void shouldCreateCodeAndValidateCode() {

		VaultResponse codeResponse = vaultOperations
				.read(String.format("totp/code/%s", keyId));

		String code = (String) codeResponse.getData().get("code");

		VaultResponse verificationResponse = vaultOperations.write(
				String.format("totp/code/%s", keyId),
				Collections.singletonMap("code", code));

		assertThat(verificationResponse.getData()).containsEntry("valid", true);
	}

	/**
	 * Renders light modules as blocks, two matrix rows per line, assuming a dark terminal
	 * background.
	 */
	static String toText(BitMatrix matrix) {

		StringBuilder text = new StringBuilder();
		for (int y = 0; y < matrix.getHeight(); y += 2) {
			for (int x = 0; x < matrix.getWidth(); x++) {
				boolean upper = !matrix.get(x, y);
				boolean lower = y + 1 >= matrix.getHeight() || !matrix.get(x, y + 1);
				text.append(upper ? (lower ? '█' : '▀') : (lower ? '▄' : ' '));
			}
			text.append('\n');
		}
		return text.toString();
	}
}
