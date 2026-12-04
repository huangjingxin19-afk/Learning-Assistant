package cn.local.studyreminder;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class AnnualStudyTest {
    public static void main(String[] args) {
        Map<LocalDate, long[]> days = new HashMap<>();
        days.put(LocalDate.of(2023, 12, 31), new long[]{500, 200});
        days.put(LocalDate.of(2024, 1, 1), new long[]{20, 40});
        days.put(LocalDate.of(2024, 2, 1), new long[]{0, 60});
        days.put(LocalDate.of(2024, 2, 29), new long[]{80, 120});
        days.put(LocalDate.of(2024, 3, 1), new long[]{0, 0});
        days.put(LocalDate.of(2024, 5, 15), new long[]{100, 20});
        days.put(LocalDate.of(2024, 5, 16), new long[]{500, 200});
        days.put(LocalDate.of(2024, 12, 31), new long[]{120, 240});
        days.put(LocalDate.of(2025, 1, 1), new long[]{1000, 2000});

        AnnualStudy partial = AnnualStudy.from(2024, LocalDate.of(2024, 5, 15), days, d -> d[0] + d[1]);
        month(partial, 1, AnnualStudy.Status.STUDIED, 60);
        month(partial, 2, AnnualStudy.Status.STUDIED, 260);
        month(partial, 3, AnnualStudy.Status.ZERO, 0);
        month(partial, 4, AnnualStudy.Status.MISSING, 0);
        month(partial, 5, AnnualStudy.Status.STUDIED, 120);
        for (int m = 6; m <= 12; m++) month(partial, m, AnnualStudy.Status.FUTURE, 0);
        check(partial.hasRecords && partial.studyMillis == 440, "partial-year total");

        LocalDate today = LocalDate.of(2025, 1, 1);
        AnnualStudy full = AnnualStudy.from(2024, today, days, d -> d[0] + d[1]);
        month(full, 12, AnnualStudy.Status.STUDIED, 360);
        check(full.studyMillis == 1500, "full-year total excludes both neighboring years");
        AnnualStudy neighboring = AnnualStudy.from(2025, today, days, d -> d[0] + d[1]);
        check(neighboring.studyMillis == 3000, "new year's first day");
        month(neighboring, 2, AnnualStudy.Status.FUTURE, 0);

        AnnualStudy empty = AnnualStudy.from(2024, today, Collections.<LocalDate, Long>emptyMap(), Long::longValue);
        for (int m = 1; m <= 12; m++) month(empty, m, AnnualStudy.Status.MISSING, 0);
        check(!empty.hasRecords && empty.studyMillis == 0, "empty year");
        AnnualStudy zero = AnnualStudy.from(2024, today,
                Collections.singletonMap(LocalDate.of(2024, 3, 1), 0L), Long::longValue);
        check(zero.hasRecords && zero.studyMillis == 0, "zero study with a recorded day");
        System.out.println("Annual study checks passed");
    }

    private static void month(AnnualStudy year, int number, AnnualStudy.Status status, long millis) {
        AnnualStudy.Month month = year.month(number - 1);
        check(month.start.getMonthValue() == number && month.start.getDayOfMonth() == 1
                && month.status == status && month.studyMillis == millis, "month " + number);
    }

    private static void check(boolean matches, String name) {
        if (!matches) throw new AssertionError(name);
    }
}
