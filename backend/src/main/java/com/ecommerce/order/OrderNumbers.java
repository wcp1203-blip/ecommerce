package com.ecommerce.order;

import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 產生訂單編號，例如 {@code EC261225K7Q2M9XA}：EC ＋ 台灣日期 yyMMdd ＋ 8 碼隨機英數，共 16 碼
 * （openapi.yaml 的 OrderNo：英數、上限 20 碼）。
 *
 * <p>
 * 為什麼不用流水號（EC2612250001）：流水號看得出一天賣了幾張，也猜得到別人的訂單編號。
 * 雖然查別人的訂單會回 404，還是不要讓編號洩漏資訊。8 碼隨機有 32^8 ≈ 1.1 兆種，同一天撞號的機率可以忽略；
 * 真的撞到，資料庫的 UNIQUE 會擋下來，那次下單失敗重試就好。
 */
final class OrderNumbers {

	private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyMMdd");

	/** 不用 0/O、1/I：客人念給客服聽時不會搞混 */
	private static final char[] ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();

	private static final SecureRandom RANDOM = new SecureRandom();

	private OrderNumbers() {
	}

	static String next() {
		StringBuilder no = new StringBuilder("EC").append(LocalDate.now(TAIPEI).format(DATE));
		for (int i = 0; i < 8; i++) {
			no.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
		}
		return no.toString();
	}

}
