package com.observability.display;

public class DisplayConfigConflictException extends IllegalStateException {
    public DisplayConfigConflictException() {
        super("display config version conflict; reload and review your draft");
    }
}
