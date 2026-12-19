package software.ulpgc.attendance.tracking.infrastructure.adapters.output;

import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;

import java.io.IOException;
import java.io.PrintStream;

public class ConsoleEventPublisher implements EventPublisher {
    private final PrintStream output;

    public ConsoleEventPublisher(PrintStream output) {
        this.output = output;
    }

    @Override
    public void publish(CapturedPunch punch) throws IOException {
        output.println(PunchJson.encode(punch));
        if (output.checkError())
            throw new IOException("Could not write the simulated event");
    }
}
