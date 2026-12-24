package com.tomatolive.common;

import java.util.Map;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    public static Map<String, Object> body(int status, String message) {
        return Map.of("error", Map.of("status", status, "message", message));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> api(ApiException e) {
        return ResponseEntity.status(e.status).contentType(MediaType.APPLICATION_JSON)
                .body(body(e.status.value(), e.getMessage()));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> denied(AccessDeniedException e) {
        return ResponseEntity.status(403).body(body(403, "Forbidden"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> other(Exception e) {
        logger.error("Unhandled error", e);
        return ResponseEntity.status(500).body(body(500, "Internal error"));
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object ignored,
                                                             HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = status.value() == 400 ? "Invalid request" : "Request failed";
        return new ResponseEntity<>(body(status.value(), message), headers, status);
    }
}