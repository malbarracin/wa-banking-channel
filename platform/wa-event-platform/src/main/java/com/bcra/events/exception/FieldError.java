package com.bcra.events.exception;

/** Detalle de validación de un campo. */
public record FieldError(String field, String message) { }
