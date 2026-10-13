package com.centsible.app.web;

import com.centsible.core.common.SupportedDates;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;

/**
 * A {@link LocalDate} within {@link SupportedDates} (1970-01-01 to 2100-12-31). {@code null} is valid; combine with
 * {@code @NotNull} when the date is required. The services check the same range, so this is the early 400.
 */
@Documented
@Constraint(validatedBy = SupportedDate.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface SupportedDate {

    String message() default "must be between 1970-01-01 and 2100-12-31";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    final class Validator implements ConstraintValidator<SupportedDate, LocalDate> {
        @Override
        public boolean isValid(LocalDate value, ConstraintValidatorContext context) {
            return value == null || SupportedDates.isSupported(value);
        }
    }
}
