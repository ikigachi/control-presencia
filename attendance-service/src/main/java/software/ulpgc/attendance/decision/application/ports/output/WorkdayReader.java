package software.ulpgc.attendance.decision.application.ports.output;

import software.ulpgc.attendance.decision.application.domain.model.PunchDecision.Accepted;
import software.ulpgc.attendance.decision.application.domain.model.HistoryQuery;
import software.ulpgc.attendance.schedule.application.domain.model.AssignmentCalendar;

import java.io.IOException;
import java.util.List;

public interface WorkdayReader {
    Workdays read(HistoryQuery query) throws IOException;

    record Workdays(List<AssignmentCalendar> calendars, List<Accepted> punchesInStorageOrder) {
        public Workdays {
            calendars = List.copyOf(calendars);
            punchesInStorageOrder = List.copyOf(punchesInStorageOrder);
        }
    }
}
