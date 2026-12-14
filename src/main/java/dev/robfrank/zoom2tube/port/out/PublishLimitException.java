package dev.robfrank.zoom2tube.port.out;

/** The publisher accepts no more uploads for now. */
public class PublishLimitException extends RuntimeException {

    public PublishLimitException(String message) {
        super(message);
    }
}
