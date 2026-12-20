package software.ulpgc.attendance.schedule.infrastructure;

import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance;
import software.ulpgc.attendance.decision.application.domain.model.DailyAttendance.PeriodAttendance;

import java.io.PrintStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

final class DailySummaryReport {
    static void print(PrintStream output, LocalDate date, List<DailyAttendance> summaries) {
        output.printf("Attendance summary for %s%n", date);
        if (summaries.isEmpty())
            output.println("No assigned employees.");
        for (var summary : summaries) {
            var assignment = summary.assignment();
            output.printf("%s at %s | expected %d min | worked %d min | deviation %+d min%s%n",
                    assignment.employee(), assignment.building(), summary.expected().toMinutes(),
                    summary.worked().toMinutes(), signedMinutes(summary.deviation()),
                    summary.provisional() ? " | provisional" : "");
            if (summary.periods().isEmpty())
                output.println("  Off duty");
            for (var period : summary.periods())
                printPeriod(output, period, assignment.schedule().schedule().zone());
        }
    }

    private static void printPeriod(PrintStream output, PeriodAttendance period, ZoneId zone) {
        var times = period.planned().times();
        output.printf("  %s to %s | %s", times.start().atZone(zone).toOffsetDateTime(),
                times.end().atZone(zone).toOffsetDateTime(), period.status().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        printIncidence(output, "late", period.lateBy());
        printIncidence(output, "left early", period.leftEarlyBy());
        output.println();
    }

    private static void printIncidence(PrintStream output, String label, Duration duration) {
        if (!duration.isZero()) {
            long minutes = duration.toMinutes();
            output.printf(" | %s %s min", label, minutes == 0 ? "<1" : Long.toString(minutes));
        }
    }

    private static long signedMinutes(Duration duration) {
        return duration.isNegative() ? -duration.negated().toMinutes() : duration.toMinutes();
    }
}
