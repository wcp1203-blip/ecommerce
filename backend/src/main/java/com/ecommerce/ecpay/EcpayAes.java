package com.ecommerce.ecpay;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 綠界電子發票的 Data 欄位加解密：URL encode → AES-128-CBC（PKCS7）→ Base64。
 * 規格與測試範例：https://developers.ecpay.com.tw/7958/
 *
 * <p>
 * IV 固定、沒有訊息驗證碼，是綠界規定的格式，不要拿來加密我們自己的資料。真偽和保密主要靠 HTTPS。
 */
final class EcpayAes {

	private final SecretKeySpec key;

	private final IvParameterSpec iv;

	EcpayAes(String hashKey, String hashIv) {
		this.key = new SecretKeySpec(hashKey.getBytes(StandardCharsets.UTF_8), "AES");
		this.iv = new IvParameterSpec(hashIv.getBytes(StandardCharsets.UTF_8));
	}

	String encrypt(String plain) {
		byte[] encoded = URLEncoder.encode(plain, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
		return Base64.getEncoder().encodeToString(run(Cipher.ENCRYPT_MODE, encoded));
	}

	/** @throws IllegalArgumentException 不是用同一組金鑰加密的，或格式不對 */
	String decrypt(String data) {
		byte[] encoded = run(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(data));
		return URLDecoder.decode(new String(encoded, StandardCharsets.UTF_8), StandardCharsets.UTF_8);
	}

	private byte[] run(int mode, byte[] input) {
		try {
			// Java 的 PKCS5Padding 在 AES 就是 PKCS7
			Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
			cipher.init(mode, this.key, this.iv);
			return cipher.doFinal(input);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException("綠界發票資料加解密失敗，檢查 ECPAY_INVOICE_HASH_KEY、HASH_IV", ex);
		}
	}

}
