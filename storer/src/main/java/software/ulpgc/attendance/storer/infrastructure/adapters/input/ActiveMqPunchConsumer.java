package software.ulpgc.attendance.storer.infrastructure.adapters.input;

import jakarta.jms.ConnectionFactory;
import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSException;
import jakarta.jms.Message;
import jakarta.jms.MessageProducer;
import jakarta.jms.Session;
import jakarta.jms.TextMessage;
import software.ulpgc.attendance.archive.application.ports.output.CapturedPunchStore;
import software.ulpgc.attendance.archive.infrastructure.json.PunchJson;

import java.io.IOException;
import java.io.PrintStream;
import java.util.function.BooleanSupplier;

public final class ActiveMqPunchConsumer {
    private final ConnectionFactory connections;
    private final String queue;
    private final CapturedPunchStore store;
    private final PrintStream output;
    private final PrintStream errors;

    public ActiveMqPunchConsumer(ConnectionFactory connections, String queue, CapturedPunchStore store,
                                 PrintStream output, PrintStream errors) {
        this.connections = connections;
        this.queue = queue;
        this.store = store;
        this.output = output;
        this.errors = errors;
    }

    public void consumeWhile(BooleanSupplier running) throws JMSException {
        String quarantineQueue = queue + ".rejected";
        try (var connection = connections.createConnection();
             var session = connection.createSession(Session.SESSION_TRANSACTED);
             var consumer = session.createConsumer(session.createQueue(queue));
             var quarantine = session.createProducer(session.createQueue(quarantineQueue))) {
            quarantine.setDeliveryMode(DeliveryMode.PERSISTENT);
            connection.start();
            output.println("Consuming punches from " + queue);
            while (running.getAsBoolean()) {
                Message message = consumer.receive(500);
                if (message != null)
                    handle(session, quarantine, message);
            }
        }
    }

    private void handle(Session session, MessageProducer quarantine, Message message) throws JMSException {
        String messageId = message.getJMSMessageID();
        try {
            if (!(message instanceof TextMessage text))
                throw new IllegalArgumentException("Expected a JSON text message");
            store.save(PunchJson.decodeMessage(text.getText()));
        } catch (IllegalArgumentException rejected) {
            quarantine.send(message);
            session.commit();
            errors.println("Moved rejected punch message " + messageId + " to " + queue + ".rejected");
            return;
        } catch (IOException failure) {
            session.rollback();
            errors.println("Could not save punch message " + messageId + ": " + failure.getMessage());
            return;
        }
        session.commit();
    }
}
