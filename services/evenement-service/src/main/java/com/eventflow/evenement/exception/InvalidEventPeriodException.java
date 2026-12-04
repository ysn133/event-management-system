package com.eventflow.evenement.exception;

public class InvalidEventPeriodException extends RuntimeException {

    public InvalidEventPeriodException() {
        this("La date et l’heure de fin doivent être postérieures au début.");
    }

    public InvalidEventPeriodException(String message) {
        super(message);
    }
}
