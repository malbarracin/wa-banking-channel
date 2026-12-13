package com.bcra.events.messaging.controller;

import com.bcra.events.messaging.service.VerificationReplayService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Support action for replaying the verification consumer's DLQ records. */
@RestController
@RequestMapping("/api/v1/verification-replays")
@ConditionalOnProperty(prefix = "events.replay", name = "enabled", havingValue = "true")
public class VerificationReplayController {
    private final VerificationReplayService replay;

    public VerificationReplayController(VerificationReplayService replay) {
        this.replay = replay;
    }

    /** Replays a diagnosed entry after bearer-token authorization. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void replay(@RequestHeader("Authorization") String authorization, @Valid @RequestBody Request request) {
        if (!authorization.startsWith("Bearer ") || authorization.length() <= 7) {
            throw new SecurityException("Support authorization required");
        }
        replay.replay(authorization.substring(7), request.partition(), request.offset(), request.diagnosisReference());
    }

    /** Location of the DLQ record and support diagnosis. */
    public record Request(@PositiveOrZero int partition, @PositiveOrZero long offset,
            @NotBlank String diagnosisReference) {
    }
}
