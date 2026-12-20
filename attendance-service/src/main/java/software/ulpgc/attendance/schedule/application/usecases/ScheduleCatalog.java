package software.ulpgc.attendance.schedule.application.usecases;

import software.ulpgc.attendance.schedule.application.domain.model.ScheduleVersion;
import software.ulpgc.attendance.schedule.application.domain.model.WorkSchedule;
import software.ulpgc.attendance.schedule.application.ports.output.ScheduleRepository;
import software.ulpgc.attendance.schedule.application.ports.output.ScheduleRepository.ScheduleNotFoundException;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class ScheduleCatalog {
    private final ScheduleRepository schedules;
    private final Clock clock;

    public ScheduleCatalog(ScheduleRepository schedules, Clock clock) {
        this.schedules = schedules;
        this.clock = clock;
    }

    public ScheduleVersion create(WorkSchedule schedule) throws IOException {
        return save(new ScheduleVersion(UUID.randomUUID(), 1, schedule, clock.instant()));
    }

    public ScheduleVersion revise(UUID id, int previousVersion, WorkSchedule schedule) throws IOException {
        if (previousVersion < 1 || previousVersion == Integer.MAX_VALUE)
            throw new IllegalArgumentException("Previous schedule version must admit a successor");
        return save(new ScheduleVersion(id, previousVersion + 1, schedule, clock.instant()));
    }

    private ScheduleVersion save(ScheduleVersion version) throws IOException {
        schedules.append(version);
        return version;
    }

    public List<ScheduleVersion> list(Optional<UUID> id) throws IOException {
        var versions = schedules.list(id);
        if (id.isPresent() && versions.isEmpty())
            throw new ScheduleNotFoundException();
        return versions;
    }

    public ScheduleVersion find(UUID id, int version) throws IOException {
        if (version < 1)
            throw new IllegalArgumentException("Schedule version must be positive");
        return schedules.list(Optional.of(id)).stream()
                .filter(schedule -> schedule.version() == version)
                .findFirst().orElseThrow(ScheduleNotFoundException::new);
    }
}
