package com.KIRA_ZINA.backend.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;

import java.time.Instant;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    public record ErrorResponse(
            String error,
            String message,
            int status,
            Instant timestamp,
            String path
    ) {}

    @ExceptionHandler(com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFound(
            com.KIRA_ZINA.backend.common.exception.ResourceNotFoundException ex, WebRequest request) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    // Unmapped/unexposed paths (e.g. unexposed actuator endpoints) surface as
    // NoResourceFoundException; map them to 404 instead of the generic 500.
    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            org.springframework.web.servlet.resource.NoResourceFoundException ex, WebRequest request) {
        return error(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    // Wrong HTTP method on a mapped path (e.g. PUT on a POST-only endpoint) must be
    // 405 Method Not Allowed, not the generic 500 from the catch-all handler;
    // supported methods folded into the error message.
    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(
            org.springframework.web.HttpRequestMethodNotSupportedException ex, WebRequest request) {
        String error = ex.getMessage();
        if (ex.getSupportedHttpMethods() != null && !ex.getSupportedHttpMethods().isEmpty()) {
            error = error + ". Supported: " + String.join(", ",
                    ex.getSupportedHttpMethods().stream().map(m -> m.name()).toList());
        }
        return error(HttpStatus.METHOD_NOT_ALLOWED, error, request);
    }

    // Bean-validation failures on @Valid request DTOs (e.g. missing ownerId on
    // POST /api/rooms) must be 400 naming the offending field, not the generic 500
    // from the catch-all handler; all field errors folded into the message as
    // "field: message".
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleMethodArgumentNotValid(
            org.springframework.web.bind.MethodArgumentNotValidException ex, WebRequest request) {
        String error = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining(", "));
        if (error.isEmpty()) {
            error = ex.getBindingResult().getAllErrors().stream()
                    .map(e -> e.getDefaultMessage() == null ? String.valueOf(e.getCode()) : e.getDefaultMessage())
                    .collect(Collectors.joining(", "));
        }
        return error(HttpStatus.BAD_REQUEST, error, request);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex, WebRequest request) {
        return error(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleHttpMessageNotReadable(
            org.springframework.http.converter.HttpMessageNotReadableException ex, WebRequest request) {
        return error(HttpStatus.BAD_REQUEST, "Invalid request format: " + ex.getMessage(), request);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleIllegalState(IllegalStateException ex, WebRequest request) {
        return error(HttpStatus.CONFLICT, ex.getMessage(), request);
    }

    @ExceptionHandler(java.lang.SecurityException.class)
    public ResponseEntity<ErrorResponse> handleSecurityException(java.lang.SecurityException ex, WebRequest request) {
        return error(HttpStatus.FORBIDDEN, ex.getMessage(), request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(Exception ex, WebRequest request) {
        log.error("Unhandled exception", ex);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", request);
    }

    private static ResponseEntity<ErrorResponse> error(HttpStatus status, String message, WebRequest request) {
        String path = request.getDescription(false).replace("uri=", "");
        ErrorResponse body = new ErrorResponse(message, message, status.value(), Instant.now(), path);
        return new ResponseEntity<>(body, status);
    }
}
