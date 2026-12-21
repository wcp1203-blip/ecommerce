package com.ecommerce.common.error;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 確認各種錯誤都回 openapi.yaml 的 Problem 格式。
 * 只起 Web 層（@WebMvcTest），不需要資料庫。
 */
@WebMvcTest(controllers = GlobalExceptionHandlerTests.ErrorTestController.class)
// 這裡只測錯誤格式，不測權限：關掉 Spring Security 的 filter，請求才到得了 Controller
@AutoConfigureMockMvc(addFilters = false)
// 測試類別裡的巢狀類別不會被自動掃描，要明確 import
@Import(GlobalExceptionHandlerTests.ErrorTestController.class)
class GlobalExceptionHandlerTests {

	@Autowired
	MockMvc mvc;

	@Test
	void apiExceptionUsesItsCodeAndStatus() throws Exception {
		mvc.perform(get("/test-errors/not-found"))
			.andExpect(status().isNotFound())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.status").value(404))
			.andExpect(jsonPath("$.title").value("Not Found"))
			.andExpect(jsonPath("$.code").value("NOT_FOUND"))
			.andExpect(jsonPath("$.detail").value("找不到商品 black-tee"))
			.andExpect(jsonPath("$.instance").value("/test-errors/not-found"));
	}

	@Test
	void apiExceptionCarriesExtraProperties() throws Exception {
		mvc.perform(get("/test-errors/out-of-stock"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("OUT_OF_STOCK"))
			.andExpect(jsonPath("$.items[0].variantId").value(12))
			.andExpect(jsonPath("$.items[0].available").value(1));
	}

	@Test
	void invalidRequestBodyListsEachField() throws Exception {
		mvc.perform(post("/test-errors/body").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("name"))
			.andExpect(jsonPath("$.errors[0].message").isNotEmpty());
	}

	@Test
	void invalidPathVariableListsTheParameter() throws Exception {
		mvc.perform(get("/test-errors/items/0"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.errors[0].field").value("id"));
	}

	@Test
	void malformedJsonIsValidationFailed() throws Exception {
		mvc.perform(post("/test-errors/body").contentType(MediaType.APPLICATION_JSON).content("{not json"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
	}

	@Test
	void unknownPathIsNotFound() throws Exception {
		mvc.perform(get("/no-such-path"))
			.andExpect(status().isNotFound())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("NOT_FOUND"));
	}

	@Test
	void wrongHttpMethodUsesStatusName() throws Exception {
		mvc.perform(post("/test-errors/not-found"))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
	}

	@Test
	void optimisticLockIsVersionConflict() throws Exception {
		mvc.perform(get("/test-errors/version-conflict"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));
	}

	@Test
	void unexpectedErrorHidesInternalDetails() throws Exception {
		mvc.perform(get("/test-errors/boom"))
			.andExpect(status().isInternalServerError())
			.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
			.andExpect(jsonPath("$.detail").value("伺服器發生錯誤，請稍後再試"))
			// 例外訊息、類別名稱、stack trace 都不能出現在回應裡
			.andExpect(content().string(not(containsString("secret-db-password"))))
			.andExpect(content().string(not(containsString("IllegalStateException"))))
			.andExpect(content().string(not(containsString("at com.ecommerce"))));
	}

	record Body(@NotBlank String name) {
	}

	@RestController
	@RequestMapping("/test-errors")
	static class ErrorTestController {

		@GetMapping("/not-found")
		void notFound() {
			throw new ApiException(ErrorCode.NOT_FOUND, "找不到商品 black-tee");
		}

		@GetMapping("/out-of-stock")
		void outOfStock() {
			throw new ApiException(ErrorCode.OUT_OF_STOCK, "庫存不足")
				.with("items", List.of(Map.of("variantId", 12, "available", 1)));
		}

		@PostMapping("/body")
		void body(@Valid @RequestBody Body body) {
		}

		@GetMapping("/items/{id}")
		void item(@PathVariable @Min(1) Long id) {
		}

		@GetMapping("/version-conflict")
		void versionConflict() {
			throw new ObjectOptimisticLockingFailureException(Object.class, 1L);
		}

		@GetMapping("/boom")
		void boom() {
			throw new IllegalStateException("secret-db-password leaked in message");
		}

	}

}
