package software.ulpgc.attendance.employeeadmin.infrastructure;

import software.ulpgc.attendance.adminweb.infrastructure.AdminApplication;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;

public class Main {
    public static void main(String[] args) {
        int status = AdminApplication.run(AdminDirectory.EMPLOYEES, args);
        if (status != 0)
            System.exit(status);
    }
}
