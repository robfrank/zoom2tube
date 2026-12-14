package dev.robfrank.zoom2tube.port.out;

/** Sign-in was rejected or is missing. */
public class AuthFailedException extends RuntimeException {

    public AuthFailedException(String message) {
        super(message);
    }
}
