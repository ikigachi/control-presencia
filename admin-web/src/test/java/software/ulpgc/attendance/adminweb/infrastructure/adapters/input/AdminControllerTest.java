package software.ulpgc.attendance.adminweb.infrastructure.adapters.input;

import org.junit.jupiter.api.Test;
import software.ulpgc.attendance.adminweb.application.DirectoryClient;
import software.ulpgc.attendance.adminweb.application.DirectoryRequestException;
import software.ulpgc.attendance.adminweb.application.DirectoryEntry;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static software.ulpgc.attendance.adminweb.infrastructure.adapters.input.AdminController.Action.REGISTER;

class AdminControllerTest {
    private static final String TOKEN = "test-form-token";
    private static final AdminForm FORM = new AdminForm(TOKEN, "employee-002", "Test & Employee");

    @Test
    void explainsFailuresWithoutMessagesAndKeepsTheRegistrationDraft() throws IOException {
        var employees = new FailingClient(new IOException());
        var response = controller(employees).submit(FORM, REGISTER);

        assertEquals(502, response.status());
        assertNull(response.location());
        assertTrue(response.html().contains("Could not complete the employee request. Please try again."));
        assertTrue(response.html().contains("value=\"employee-002\""));
        assertTrue(response.html().contains("value=\"Test &amp; Employee\""));
    }

    @Test
    void preservesTheConflictWhenReloadingTheDirectoryAlsoFails() throws IOException {
        var employees = new FailingClient(new DirectoryRequestException(
                DirectoryRequestException.Reason.CONFLICT, "Employee id already exists"));
        employees.directoryUnavailable = true;

        var response = controller(employees).submit(FORM, REGISTER);

        assertEquals(409, response.status());
        assertTrue(response.html().contains("Employee id already exists"));
        assertTrue(response.html().contains("<dd>—</dd>"));
        assertTrue(response.html().contains("value=\"Test &amp; Employee\""));
    }

    @Test
    void preservesInterruptionWithoutStartingAnotherRequest() throws IOException {
        var employees = new FailingClient(null);
        try {
            var response = controller(employees).submit(FORM, REGISTER);

            assertEquals(503, response.status());
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(0, employees.listCalls);
            assertTrue(response.html().contains("value=\"employee-002\""));
        } finally {
            Thread.interrupted();
        }
    }

    private static AdminController controller(DirectoryClient employees) throws IOException {
        var directory = AdminDirectory.EMPLOYEES;
        return new AdminController(directory, employees, new AdminPage(directory, AdminResources.load()), TOKEN);
    }

    private static final class FailingClient implements DirectoryClient {
        private final IOException failure;
        private boolean directoryUnavailable;
        private int listCalls;

        private FailingClient(IOException failure) {
            this.failure = failure;
        }

        @Override
        public List<DirectoryEntry> list() throws IOException {
            listCalls++;
            if (directoryUnavailable)
                throw new IOException("Directory unavailable");
            return List.of();
        }

        @Override
        public DirectoryEntry register(String id, String name) throws IOException, InterruptedException {
            if (failure == null)
                throw new InterruptedException();
            throw failure;
        }

        @Override
        public DirectoryEntry deactivate(String id) {
            throw new AssertionError("Deactivation was not requested");
        }
    }
}
