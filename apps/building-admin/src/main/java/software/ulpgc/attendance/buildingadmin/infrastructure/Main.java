package software.ulpgc.attendance.buildingadmin.infrastructure;

import software.ulpgc.attendance.adminweb.infrastructure.AdminApplication;
import software.ulpgc.attendance.adminweb.infrastructure.AdminDirectory;

public class Main {
    public static void main(String[] args) {
        int status = AdminApplication.run(AdminDirectory.BUILDINGS, args);
        if (status != 0)
            System.exit(status);
    }
}
