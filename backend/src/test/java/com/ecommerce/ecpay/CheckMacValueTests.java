package com.ecommerce.ecpay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.ecommerce.ecpay.CheckMacValue.Algorithm;

/**
 * 用綠界官方文件的範例驗證演算法：同樣的輸入要得到和文件一模一樣的檢查碼。
 *
 * <p>
 * 這裡的 HashKey、HashIV 是綠界文件公開的「測試用」金鑰，不是我們的金鑰。
 */
class CheckMacValueTests {

	// 金流（AIO）官方範例：https://developers.ecpay.com.tw/?p=2902
	static final String AIO_HASH_KEY = "pwFHCqoQZGmho4w6"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String AIO_HASH_IV = "EkRm7iFT261dpevs"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String AIO_EXPECTED = "6C51C9E6888DE861FD62FB1DD17029FC742634498FD813DC43D4243B5685B840";

	// 物流官方範例：https://developers.ecpay.com.tw/?p=7424
	static final String LOGISTICS_HASH_KEY = "XBERn1YOvpM9nfZc"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String LOGISTICS_HASH_IV = "h1ONHk4P4yqbl5LK"; // gitleaks:allow 綠界文件公開的測試金鑰

	static final String LOGISTICS_EXPECTED = "692FD6E2CDB539CCDB7206C76DC239AD";

	final CheckMacValue aio = new CheckMacValue(AIO_HASH_KEY, AIO_HASH_IV, Algorithm.SHA256);

	final CheckMacValue logistics = new CheckMacValue(LOGISTICS_HASH_KEY, LOGISTICS_HASH_IV, Algorithm.MD5);

	/** 官方範例的參數，順序照文件（刻意沒排序，測試排序邏輯）。 */
	static Map<String, String> aioExample() {
		Map<String, String> p = new LinkedHashMap<>();
		p.put("TradeDesc", "促銷方案");
		p.put("PaymentType", "aio");
		p.put("MerchantTradeDate", "2023/03/12 15:30:23");
		p.put("MerchantTradeNo", "ecpay20230312153023");
		p.put("MerchantID", "3002607");
		p.put("ReturnURL", "https://www.ecpay.com.tw/receive.php");
		p.put("ItemName", "Apple iphone 15");
		p.put("TotalAmount", "30000");
		p.put("ChoosePayment", "ALL");
		p.put("EncryptType", "1");
		return p;
	}

	static Map<String, String> logisticsExample() {
		Map<String, String> p = new LinkedHashMap<>();
		p.put("MerchantID", "2000933");
		p.put("MerchantTradeNo", "A20130312153023");
		p.put("MerchantTradeDate", "2013/03/12 15:30:23");
		p.put("LogisticsType", "CVS");
		p.put("LogisticsSubType", "FAMIC2C");
		p.put("GoodsAmount", "1000");
		p.put("IsCollection", "N");
		p.put("ServerReplyURL", "https://www.ecpay.com.tw/ServerReplyURL");
		p.put("SenderName", "寄件者姓名");
		p.put("ReceiverName", "收件者姓名");
		p.put("ReceiverStoreID", "001779");
		return p;
	}

	@Nested
	class 官方範例 {

		@Test
		void 金流SHA256和文件一致() {
			assertThat(aio.sign(aioExample())).isEqualTo(AIO_EXPECTED);
		}

		@Test
		void 物流MD5和文件一致() {
			assertThat(logistics.sign(logisticsExample())).isEqualTo(LOGISTICS_EXPECTED);
		}

		@Test
		void 參數順序不影響結果() {
			assertThat(aio.sign(new HashMap<>(aioExample()))).isEqualTo(AIO_EXPECTED);
		}

		@Test
		void 參數裡已經有CheckMacValue會被忽略() {
			Map<String, String> p = aioExample();
			p.put("CheckMacValue", "WHATEVER");
			assertThat(aio.sign(p)).isEqualTo(AIO_EXPECTED);
		}

	}

	@Nested
	class 驗證綠界通知 {

		Map<String, String> signedNotification() {
			Map<String, String> p = aioExample();
			p.put("CheckMacValue", AIO_EXPECTED);
			return p;
		}

		@Test
		void 檢查碼正確() {
			assertThat(aio.verify(signedNotification())).isTrue();
		}

		@Test
		void 檢查碼大小寫不同也接受() {
			Map<String, String> p = signedNotification();
			p.put("CheckMacValue", AIO_EXPECTED.toLowerCase());
			assertThat(aio.verify(p)).isTrue();
		}

		@Test
		void 金額被竄改() {
			Map<String, String> p = signedNotification();
			p.put("TotalAmount", "1");
			assertThat(aio.verify(p)).isFalse();
		}

		@Test
		void 多塞一個參數() {
			Map<String, String> p = signedNotification();
			p.put("RtnCode", "1");
			assertThat(aio.verify(p)).isFalse();
		}

		@Test
		void 沒有檢查碼() {
			assertThat(aio.verify(aioExample())).isFalse();
		}

		@Test
		void 檢查碼是空的() {
			Map<String, String> p = signedNotification();
			p.put("CheckMacValue", " ");
			assertThat(aio.verify(p)).isFalse();
		}

		@Test
		void 用別的金鑰簽的() {
			CheckMacValue attacker = new CheckMacValue("attackerKey12345", "attackerIv123456", Algorithm.SHA256);
			Map<String, String> p = aioExample();
			p.put("CheckMacValue", attacker.sign(p));
			assertThat(aio.verify(p)).isFalse();
		}

		@Test
		void 金流和物流的演算法不能混用() {
			CheckMacValue md5 = new CheckMacValue(AIO_HASH_KEY, AIO_HASH_IV, Algorithm.MD5);
			Map<String, String> p = aioExample();
			p.put("CheckMacValue", md5.sign(p));
			assertThat(aio.verify(p)).isFalse();
		}

	}

	@Nested
	class URL編碼 {

		@Test
		void 空白變加號_符號照NET規則() {
			assertThat(CheckMacValue.encodeLikeDotNet("a b-_.!*()")).isEqualTo("a+b-_.!*()");
		}

		@Test
		void 其他符號照常編碼並轉小寫() {
			assertThat(CheckMacValue.encodeLikeDotNet("A=1&B/:~")).isEqualTo("a%3d1%26b%2f%3a%7e");
		}

		@Test
		void 中文用UTF8編碼() {
			assertThat(CheckMacValue.encodeLikeDotNet("促銷")).isEqualTo("%e4%bf%83%e9%8a%b7");
		}

	}

	@Nested
	class 金鑰保護 {

		@Test
		void toString不會印出金鑰() {
			assertThat(aio.toString()).doesNotContain(AIO_HASH_KEY).doesNotContain(AIO_HASH_IV);
		}

		@Test
		void 金鑰沒設定時啟動就失敗() {
			assertThatIllegalArgumentException().isThrownBy(() -> new CheckMacValue("", AIO_HASH_IV, Algorithm.SHA256))
				.withMessageContaining("HashKey");
			assertThatIllegalArgumentException().isThrownBy(() -> new CheckMacValue(AIO_HASH_KEY, null, Algorithm.SHA256))
				.withMessageContaining("HashIV");
		}

	}

}
