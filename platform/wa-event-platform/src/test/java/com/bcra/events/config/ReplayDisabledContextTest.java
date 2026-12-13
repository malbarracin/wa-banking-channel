package com.bcra.events.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bcra.events.messaging.dto.ReplayCommand;
import com.bcra.events.messaging.service.ReplayService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ReplayDisabledContextTest {
    @Autowired
    private ReplayService replayService;
    @Autowired
    private ObjectMapper mapper;

    @Test
    @DisplayName("Por defecto el contexto expone reproceso deshabilitado")
    void defaultContextKeepsReplayDisabled() {
        ObjectNode deadLetter = mapper.createObjectNode();
        deadLetter.put("sourceTopic", "wa.message.received.v1");
        deadLetter.put("sourcePartition", 0);
        deadLetter.put("sourceOffset", 1);
        deadLetter.put("originalBase64", Base64.getEncoder().encodeToString("{}".getBytes()));
        assertThat(replayService).isNotNull();
        assertThatThrownBy(() -> replayService.replay(new ReplayCommand("token", deadLetter, "CASE"), event -> {
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("disabled");
    }
}
