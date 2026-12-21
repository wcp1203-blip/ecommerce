package com.ecommerce.auth;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * 密碼不能超過 bcrypt 的上限 72 bytes（UTF-8）。
 *
 * <p>
 * bcrypt 只看前 72 bytes，超過的部分會被忽略；Spring Security 遇到太長的密碼會直接丟例外。 72 個「字元」不夠準：一個中文字是 3
 * bytes，所以要另外檢查 bytes。
 */
@Target({ FIELD, RECORD_COMPONENT })
@Retention(RUNTIME)
@Constraint(validatedBy = BcryptLength.Validator.class)
@interface BcryptLength {

	int MAX_BYTES = 72;

	String message() default "密碼太長，最多 72 bytes（英數字 72 個、中文字約 24 個）";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};

	class Validator implements ConstraintValidator<BcryptLength, String> {

		@Override
		public boolean isValid(String value, ConstraintValidatorContext context) {
			return value == null || fits(value);
		}

		/** 登入時也用這個檢查：太長的密碼不可能是對的，直接當成帳號或密碼錯誤。 */
		static boolean fits(String password) {
			return password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
		}

	}

}
