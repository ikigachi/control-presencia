package software.ulpgc.attendance.schedule.infrastructure.adapters.output;

import org.sqlite.SQLiteConfig;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

public final class ScheduleDatabase {
    private final String url;
    private final SQLiteConfig settings;

    private ScheduleDatabase(Path path) {
        url = "jdbc:sqlite:" + path.toUri().toASCIIString();
        settings = new SQLiteConfig();
        settings.enforceForeignKeys(true);
        settings.setBusyTimeout(5000);
        settings.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
    }

    public static ScheduleDatabase open(Path path) throws IOException {
        Path database = path.toAbsolutePath().normalize();
        if (database.getParent() == null || Files.isDirectory(database))
            throw new IOException("Expected a schedule database file");
        Files.createDirectories(database.getParent());
        var result = new ScheduleDatabase(database);
        result.inTransaction(connection -> {
            ScheduleSchema.initialize(connection);
            return null;
        });
        return result;
    }

    Connection connect() throws SQLException {
        return DriverManager.getConnection(url, settings.toProperties());
    }

    <T> T inTransaction(Write<T> operation) throws IOException {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                T result = operation.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new IOException("Could not update the SQLite schedule database", e);
        }
    }

    @FunctionalInterface
    interface Write<T> {
        T run(Connection connection) throws SQLException;
    }
}
