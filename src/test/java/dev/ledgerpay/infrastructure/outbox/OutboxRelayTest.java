package dev.ledgerpay.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OutboxRelayTest {

    @Mock OutboxRepository outbox;
    @Mock EventPublisher publisher;

    @Test
    void oneFailingEventDoesNotBlockTheRestOfTheBatch() throws Exception {
        OutboxEvent ok1 = event();
        OutboxEvent broken = event();
        OutboxEvent ok2 = event();
        when(outbox.lockPendingBatch(anyInt(), any())).thenReturn(List.of(ok1, broken, ok2));
        doAnswer(inv -> {
            if (inv.getArgument(0) == broken) {
                throw new IllegalStateException("broker unavailable");
            }
            return null;
        }).when(publisher).publish(any());

        var relay = new OutboxRelay(outbox, publisher, new SimpleMeterRegistry(), 100, 10);
        int published = relay.relay();

        assertThat(published).isEqualTo(2);
        assertThat(ok1.getPublishedAt()).isNotNull();
        assertThat(ok2.getPublishedAt()).isNotNull();
        assertThat(broken.getPublishedAt()).isNull();
        assertThat(broken.getAttempts()).isEqualTo(1);
        assertThat(broken.getLastError()).isEqualTo("broker unavailable");
        verify(publisher).publish(ok2);
    }

    private static OutboxEvent event() {
        return new OutboxEvent("Transfer", UUID.randomUUID(), "TransferCompletedEvent", "{}");
    }
}
