package software.ulpgc.attendance.storer.infrastructure;

import jakarta.jms.JMSException;
import jakarta.jms.JMSSecurityException;
import org.apache.activemq.ActiveMQConnectionFactory;
import software.ulpgc.attendance.storer.infrastructure.adapters.input.ActiveMqPunchConsumer;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchReader;
import software.ulpgc.attendance.archive.infrastructure.adapters.output.JsonlPunchStore;
import software.ulpgc.attendance.storer.infrastructure.adapters.output.RecoveringPunchStore;
import software.ulpgc.attendance.storer.infrastructure.configuration.StorerConfiguration;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Main {
    private static final int TIMEOUT_MILLIS = 5000;

    public static void main(String[] args) {
        if (args.length == 2 && "--read".equals(args[0])) {
            int status = printArchive(args[1]);
            if (status != 0)
                System.exit(status);
            return;
        }
        if (args.length != 1) {
            System.err.println("Usage: Main <configuration.json> or Main --read <data-lake-path>");
            System.exit(1);
        }
        var running = new AtomicBoolean(true);
        var stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(running, stopped), "storer-shutdown"));
        int status = 0;
        try {
            var configuration = StorerConfiguration.load(Path.of(args[0]));
            var connections = connections(configuration);
            var store = new RecoveringPunchStore(() -> JsonlPunchStore.open(configuration.dataLakeRoot()));
            new ActiveMqPunchConsumer(connections, configuration.queue(), store, System.out, System.err)
                    .consumeWhile(running::get);
        } catch (JMSSecurityException e) {
            System.err.println("ActiveMQ denied access. Check the broker credentials and queue permissions");
            status = 1;
        } catch (JMSException e) {
            System.err.println("Storer stopped because the ActiveMQ operation failed");
            status = 1;
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Storer failed: " + e.getMessage());
            status = 1;
        } finally {
            stopped.countDown();
        }
        if (status != 0)
            System.exit(status);
    }

    private static int printArchive(String directory) {
        try {
            for (var record : new JsonlPunchReader(Path.of(directory)).readAll())
                System.out.println(PunchJson.encodeStored(record.punch(), record.sequence()));
            return System.out.checkError() ? 1 : 0;
        } catch (IOException | IllegalArgumentException e) {
            System.err.println("Could not read the data lake: " + e.getMessage());
            return 1;
        }
    }

    private static ActiveMQConnectionFactory connections(StorerConfiguration configuration) {
        var factory = new ActiveMQConnectionFactory(credential("ACTIVEMQ_CONNECTION_USER"),
                credential("ACTIVEMQ_CONNECTION_PASSWORD"), configuration.brokerUrl() + "?connectionTimeout=" + TIMEOUT_MILLIS);
        factory.setConnectResponseTimeout(TIMEOUT_MILLIS);
        factory.setCloseTimeout(TIMEOUT_MILLIS);
        factory.getPrefetchPolicy().setQueuePrefetch(1);
        factory.getRedeliveryPolicy().setMaximumRedeliveries(3);
        factory.getRedeliveryPolicy().setInitialRedeliveryDelay(1000);
        factory.getRedeliveryPolicy().setRedeliveryDelay(1000);
        return factory;
    }

    private static String credential(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank())
            throw new IllegalArgumentException("Environment variable " + name + " is required for ActiveMQ");
        return value;
    }

    private static void stop(AtomicBoolean running, CountDownLatch stopped) {
        running.set(false);
        try {
            stopped.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
