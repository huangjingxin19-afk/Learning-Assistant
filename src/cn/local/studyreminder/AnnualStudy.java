package cn.local.studyreminder;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.ToLongFunction;

final class AnnualStudy {
    enum Status { STUDIED, ZERO, MISSING, FUTURE }

    final long studyMillis;
    final boolean hasRecords;
    private final Month[] months;

    private AnnualStudy(Month[] months) {
        this.months = months;
        long total = 0;
        boolean recorded = false;
        for (Month month : months) {
            total += month.studyMillis;
            recorded |= month.status == Status.STUDIED || month.status == Status.ZERO;
        }
        studyMillis = total;
        hasRecords = recorded;
    }

    static <T> AnnualStudy from(int year, LocalDate today, Map<LocalDate, T> days, ToLongFunction<T> study) {
        long[] millis = new long[12];
        boolean[] seen = new boolean[12];
        for (Map.Entry<LocalDate, T> entry : days.entrySet()) {
            LocalDate date = entry.getKey();
            if (date.getYear() != year || date.isAfter(today)) continue;
            int index = date.getMonthValue() - 1;
            millis[index] += study.applyAsLong(entry.getValue());
            seen[index] = true;
        }
        Month[] months = new Month[12];
        for (int index = 0; index < months.length; index++) {
            LocalDate start = LocalDate.of(year, index + 1, 1);
            Status status = start.isAfter(today) ? Status.FUTURE : !seen[index] ? Status.MISSING
                    : millis[index] > 0 ? Status.STUDIED : Status.ZERO;
            months[index] = new Month(start, millis[index], status);
        }
        return new AnnualStudy(months);
    }

    Month month(int index) { return months[index]; }

    static final class Month {
        final LocalDate start;
        final long studyMillis;
        final Status status;

        Month(LocalDate start, long studyMillis, Status status) {
            this.start = start;
            this.studyMillis = studyMillis;
            this.status = status;
        }
    }
}
