package com.bcra.events.contract.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import org.springframework.stereotype.Service;

/** Valida eventos operativos contra el catálogo de contratos versionados empaquetado en el classpath. */
@Service
public class EventSchemaValidator {
    private static final Map<String, String> SCHEMAS = Map.of(
            "MessageReceived:1", "wa.message.received.v1.schema.json",
            "MessageReadyToSend:1", "wa.message.ready-to-send.v1.schema.json",
            "MessageStatus:1", "wa.message.status.v1.schema.json");
    private final ObjectMapper mapper;
    private final JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);

    public EventSchemaValidator(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** Rechaza contratos desconocidos y sobres o payloads que no cumplen el esquema. */
    public void validate(JsonNode event) {
        if (event == null || !event.path("eventType").isTextual() || !event.path("eventVersion").isIntegralNumber()) {
            throw new IllegalArgumentException("Invalid event contract");
        }
        String schemaName = SCHEMAS.get(event.path("eventType").textValue() + ":" + event.path("eventVersion").asText());
        if (schemaName == null) {
            throw new IllegalArgumentException("Unknown event contract");
        }
        try (InputStream schemaStream = resource(schemaName); InputStream envelopeStream = resource("event-envelope.v1.schema.json")) {
            JsonNode schema = mapper.readTree(schemaStream);
            JsonNode envelope = mapper.readTree(envelopeStream);
            // Resolve the catalog's local reference without depending on filesystem or network access.
            ((com.fasterxml.jackson.databind.node.ObjectNode) schema).remove("$id");
            ((com.fasterxml.jackson.databind.node.ObjectNode) envelope).remove("$id");
            ((com.fasterxml.jackson.databind.node.ObjectNode) schema.path("allOf").get(0)).remove("$ref");
            ((com.fasterxml.jackson.databind.node.ArrayNode) schema.path("allOf")).set(0, envelope);
            JsonSchema validator = factory.getSchema(schema);
            if (!validator.validate(event).isEmpty()) {
                throw new IllegalArgumentException("Event does not match its contract");
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot load event contracts", exception);
        }
    }

    private InputStream resource(String name) {
        InputStream stream = getClass().getResourceAsStream("/contracts/events/" + name);
        if (stream == null) {
            throw new IllegalStateException("Missing event contract: " + name);
        }
        return stream;
    }
}
