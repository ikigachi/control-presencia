package software.ulpgc.attendance.decision.application.ports.output;

import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

public interface WorkdayReader {
    Workday read(LocalDate date) throws IOException;

    record Workday(List<AssignmentCalendar> calendars, List<Accepted> punchesInStorageOrder) {
        public Workday {
            calendars = List.copyOf(calendars);
            punchesInStorageOrder = List.copyOf(punchesInStorageOrder);
        }
    }
}
