package com.ecommerce.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTests {

	static final String SECRET = "a".repeat(ClientIpResolver.MIN_SECRET_LENGTH);

	static MockHttpServletRequest request(String clientIp, String secret) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("10.0.0.5");
		if (clientIp != null) {
			request.addHeader(ClientIpResolver.CLIENT_IP_HEADER, clientIp);
		}
		if (secret != null) {
			request.addHeader(ClientIpResolver.SECRET_HEADER, secret);
		}
		return request;
	}

	@Test
	void 密鑰正確_用前端給的IP_IPv4和IPv6都可以() {
		var resolver = new ClientIpResolver(SECRET);
		assertThat(resolver.resolve(request("198.51.100.7", SECRET))).isEqualTo("198.51.100.7");
		assertThat(resolver.resolve(request("2001:db8::1", SECRET))).isEqualTo("2001:db8::1");
	}

	@Test
	void 密鑰錯誤_沒帶密鑰_沒帶IP_都用連線的IP() {
		var resolver = new ClientIpResolver(SECRET);
		assertThat(resolver.resolve(request("198.51.100.7", SECRET + "x"))).isEqualTo("10.0.0.5");
		assertThat(resolver.resolve(request("198.51.100.7", null))).isEqualTo("10.0.0.5");
		assertThat(resolver.resolve(request(null, SECRET))).isEqualTo("10.0.0.5");
	}

	@Test
	void 沒設定密鑰時_一律不採用前端的IP() {
		var resolver = new ClientIpResolver("");
		assertThat(resolver.resolve(request("198.51.100.7", ""))).isEqualTo("10.0.0.5");
		assertThat(resolver.resolve(request("198.51.100.7", null))).isEqualTo("10.0.0.5");
	}

	@Test
	void IP欄位有奇怪的字元或太長_不採用() {
		var resolver = new ClientIpResolver(SECRET);
		assertThat(resolver.resolve(request("1.2.3.4, 5.6.7.8", SECRET))).isEqualTo("10.0.0.5");
		assertThat(resolver.resolve(request("1.2.3.4\r\nX-Evil: 1", SECRET))).isEqualTo("10.0.0.5");
		assertThat(resolver.resolve(request("1".repeat(46), SECRET))).isEqualTo("10.0.0.5");
	}

	@Test
	void 密鑰太短就啟動失敗() {
		assertThatThrownBy(() -> new ClientIpResolver("too-short")).isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("PROXY_SECRET");
	}

}
