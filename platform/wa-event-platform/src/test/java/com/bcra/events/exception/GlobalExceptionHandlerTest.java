package com.bcra.events.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;

class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("Devuelve detalles de validación sin exponer valores")
    void returnsValidationDetails() {
        var binding = new BeanPropertyBindingResult(new Object(), "request");
        binding.rejectValue("", "invalid", "inválido");
        var exception = mock(MethodArgumentNotValidException.class);
        when(exception.getBindingResult()).thenReturn(binding);
        var response = handler.validation(exception);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
        assertThat(response.getBody().timestamp()).isNotNull();
        assertThat(handler.constraint(new ConstraintViolationException(Set.of())).getBody().details()).isEmpty();
    }

    @Test
    @DisplayName("Traduce errores y mantiene el detalle interno fuera de la respuesta")
    void translatesErrors() {
        assertThat(handler.badRequest(new IllegalArgumentException()).getBody().code()).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThat(handler.notFound(new NotFoundException("No existe") { }).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(handler.conflict(new ConflictException("Conflicto") { }).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        var response = handler.unexpected(new IllegalStateException("secreto"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody().message()).doesNotContain("secreto");
        assertThat(response.getBody().details()).isEqualTo(List.of());
    }
}
