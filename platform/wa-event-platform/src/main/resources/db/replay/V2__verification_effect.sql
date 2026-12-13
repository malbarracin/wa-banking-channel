CREATE TABLE verification_effect (
    sequence_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    consumer_group VARCHAR(255) NOT NULL,
    event_id VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    UNIQUE (consumer_group, event_id)
);
