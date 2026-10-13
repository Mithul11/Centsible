package com.centsible.core.common;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/** Timestamps are stored in UTC; calendar dates the user sees are in India time. */
public final class TimeZones {

    public static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private TimeZones() {
    }

    /** Today's date in India for the given clock. */
    public static LocalDate todayInIndia(Clock clock) {
        return LocalDate.now(clock.withZone(INDIA));
    }
}
