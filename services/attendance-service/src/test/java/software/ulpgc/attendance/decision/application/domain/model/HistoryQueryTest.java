package software.ulpgc.attendance.decision.application.domain.model;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class HistoryQueryTest {
    private static final LocalDate FROM = LocalDate.of(2026, 12, 14);
    private static final LocalDate TO = FROM.plusDays(3);

    @Test
    void buildsIndependentQueriesAndKeepsPreviouslyBuiltFilters() {
        var builder = HistoryQuery.builder().between(FROM, TO);
        var all = builder.build();
        var filtered = builder.forEmployee("employee-001").onlyIncidents().build();
        builder.forEmployee("employee-002").between(TO, TO);

        assertTrue(all.employee().isEmpty());
        assertFalse(all.incidentsOnly());
        assertEquals(FROM, all.dates().from());
        assertEquals(TO, filtered.dates().to());
        assertEquals("employee-001", filtered.employee().orElseThrow());
        assertTrue(filtered.incidentsOnly());
        assertEquals(all, HistoryQuery.builder().between(FROM, TO).build());
    }

    @Test
    void rejectsMissingOrReversedDatesAndMalformedEmployeeIds() {
        assertThrows(IllegalArgumentException.class, () -> HistoryQuery.builder().build());
        assertThrows(IllegalArgumentException.class, () -> HistoryQuery.builder().between(TO, FROM).build());
        assertThrows(IllegalArgumentException.class, () ->
                HistoryQuery.builder().between(FROM, TO).forEmployee("../employee").build());
    }
}
