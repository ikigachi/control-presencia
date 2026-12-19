package software.ulpgc.attendance.tracking.infrastructure.adapters.output;

import jakarta.jms.DeliveryMode;
import jakarta.jms.JMSException;
import jakarta.jms.JMSSecurityException;
import jakarta.jms.Session;
import org.apache.activemq.ActiveMQConnectionFactory;
import software.ulpgc.attendance.application.domain.model.CapturedPunch;
import software.ulpgc.attendance.tracking.application.ports.output.EventPublisher;

import java.io.IOException;
import java.net.URI;

public final class ActiveMqEventPublisher implements EventPublisher {
    private static final int TIMEOUT_MILLIS = 5000;

    private final ActiveMQConnectionFactory connections;
    private final String queue;

    public ActiveMqEventPublisher(URI brokerUrl, String queue, String user, String password) {
        this.queue = queue;
        connections = new ActiveMQConnectionFactory(user, password, brokerUrl + "?connectionTimeout=" + TIMEOUT_MILLIS);
        connections.setConnectResponseTimeout(TIMEOUT_MILLIS);
        connections.setSendTimeout(TIMEOUT_MILLIS);
        connections.setCloseTimeout(TIMEOUT_MILLIS);
        connections.setAlwaysSyncSend(true);
    }

    @Override
    public void publish(CapturedPunch punch) throws IOException {
        boolean sending = false;
        boolean confirmed = false;
        try (var connection = connections.createConnection();
             var session = connection.createSession(false, Session.AUTO_ACKNOWLEDGE);
             var producer = session.createProducer(session.createQueue(queue))) {
            producer.setDeliveryMode(DeliveryMode.PERSISTENT);
            var message = session.createTextMessage(PunchJson.encode(punch));
            sending = true;
            producer.send(message);
            confirmed = true;
        } catch (JMSSecurityException e) {
            throw new IOException("ActiveMQ denied access. Check the broker credentials and queue permissions", e);
        } catch (JMSException e) {
            if (confirmed)
                throw new IOException("ActiveMQ confirmed the punch but could not close the connection: " + punch.eventId(), e);
            if (sending)
                throw new IOException("ActiveMQ delivery was not confirmed for punch " + punch.eventId(), e);
            throw new IOException("Could not open the ActiveMQ publisher", e);
        }
    }
}
