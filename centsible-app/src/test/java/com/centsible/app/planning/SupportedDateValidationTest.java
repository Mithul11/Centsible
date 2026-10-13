package com.centsible.app.planning;

import com.centsible.app.planning.PlanningDtos.ContributionRequest;
import com.centsible.app.planning.PlanningDtos.CreateGoalRequest;
import com.centsible.app.planning.PlanningDtos.CreateLoanRequest;
import com.centsible.app.planning.PlanningDtos.PlannedEventRequest;
import com.centsible.core.plan.PlannedEvent;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Request dates outside 1970-01-01..2100-12-31 fail Bean Validation (a 400), before any service is called. */
class SupportedDateValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static <T> Set<String> invalidFields(T request) {
        return validator.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(java.util.stream.Collectors.toSet());
    }

    private static CreateLoanRequest loan(LocalDate firstDue) {
        return new CreateLoanRequest("Car", "500000", null, "9", 60, firstDue, null);
    }

    @Test
    void loan_first_due_date_bounds() {
        assertThat(invalidFields(loan(LocalDate.of(1970, 1, 1)))).isEmpty();
        assertThat(invalidFields(loan(LocalDate.of(2100, 12, 31)))).isEmpty();
        assertThat(invalidFields(loan(LocalDate.of(1969, 12, 31)))).containsExactly("firstDueDate");
        assertThat(invalidFields(loan(LocalDate.of(2101, 1, 1)))).containsExactly("firstDueDate");
        assertThat(invalidFields(loan(LocalDate.MAX))).containsExactly("firstDueDate");
    }

    @Test
    void goal_contribution_and_planned_event_dates_are_bounded() {
        assertThat(invalidFields(new CreateGoalRequest("Trip", "50000", null, LocalDate.of(2101, 1, 1))))
                .containsExactly("targetDate");
        assertThat(invalidFields(new ContributionRequest("100", LocalDate.of(1969, 12, 31), null)))
                .containsExactly("date");
        assertThat(invalidFields(new ContributionRequest("100", null, null))).isEmpty();
        assertThat(invalidFields(new PlannedEventRequest("Insurance", PlannedEvent.Kind.EXPENSE, "12000", null,
                LocalDate.MIN, null, null))).containsExactly("date");
    }
}
