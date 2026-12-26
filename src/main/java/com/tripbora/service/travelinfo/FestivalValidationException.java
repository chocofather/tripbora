package com.tripbora.service.travelinfo;

public class FestivalValidationException extends RuntimeException {
    public enum Reason { INPUT, DUPLICATE, UPSTREAM, CONFIGURATION }

    private final String field;
    private final Reason reason;

    public FestivalValidationException(String field, String message) {
        this(field, message, Reason.INPUT);
    }

    public FestivalValidationException(String field, String message, Reason reason) {
        super(message);
        this.field = field;
        this.reason = reason;
    }

    public String getField() {
        return field;
    }

    public Reason reason() {
        return reason;
    }
}
