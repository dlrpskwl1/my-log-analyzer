package org.myloganalyzer;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

enum ReportPeriod {
    DAILY, WEEKLY, MONTHLY, QUARTERLY, YEARLY, CUSTOM;

    Window calendar(LocalDate anchor) {
        LocalDate from = switch (this) {
            case DAILY -> anchor;
            case WEEKLY -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTHLY -> anchor.withDayOfMonth(1);
            case QUARTERLY -> anchor.withMonth(((anchor.getMonthValue() - 1) / 3) * 3 + 1).withDayOfMonth(1);
            case YEARLY -> anchor.withDayOfYear(1);
            case CUSTOM -> throw new IllegalArgumentException("Custom period requires both dates");
        };
        LocalDate to = switch (this) {
            case DAILY -> from.plusDays(1);
            case WEEKLY -> from.plusWeeks(1);
            case MONTHLY -> from.plusMonths(1);
            case QUARTERLY -> from.plusMonths(3);
            case YEARLY -> from.plusYears(1);
            case CUSTOM -> throw new IllegalStateException();
        };
        return new Window(from.atStartOfDay(WorkspaceData.KST).toInstant(),to.atStartOfDay(WorkspaceData.KST).toInstant());
    }

    record Window(Instant from, Instant to) {
        Window {
            if (!from.isBefore(to)) throw new IllegalArgumentException("Start must be earlier than end");
        }
    }
}
