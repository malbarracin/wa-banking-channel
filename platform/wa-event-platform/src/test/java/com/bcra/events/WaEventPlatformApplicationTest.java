package com.bcra.events;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.boot.SpringApplication;

class WaEventPlatformApplicationTest {
    @Test
    @DisplayName("Arranca la aplicación")
    void startsApplication() {
        String[] arguments = {};
        try (MockedStatic<SpringApplication> spring = Mockito.mockStatic(SpringApplication.class)) {
            WaEventPlatformApplication.main(arguments);
            spring.verify(() -> SpringApplication.run(WaEventPlatformApplication.class, arguments));
        }
    }
}
