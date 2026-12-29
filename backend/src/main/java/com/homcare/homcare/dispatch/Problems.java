package com.homcare.homcare.dispatch;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

final class Problems {
    private Problems() {}

    static ResponseStatusException conflict(String code, String message) {
        var error = new ResponseStatusException(HttpStatus.CONFLICT, message);
        error.getBody().setProperty("code", code);
        return error;
    }

    static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
