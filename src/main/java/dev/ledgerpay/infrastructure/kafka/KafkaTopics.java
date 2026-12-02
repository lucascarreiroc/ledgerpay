package dev.ledgerpay.infrastructure.kafka;

public final class KafkaTopics {

    /** Partitioned by transfer id: events of the same transfer keep their order. */
    public static final String TRANSFERS = "ledgerpay.transfers";

    /** Dead letter topic for events that failed processing after all retries. */
    public static final String TRANSFERS_DLT = TRANSFERS + ".DLT";

    public static final String HEADER_EVENT_ID = "eventId";
    public static final String HEADER_EVENT_TYPE = "eventType";

    private KafkaTopics() {
    }
}
