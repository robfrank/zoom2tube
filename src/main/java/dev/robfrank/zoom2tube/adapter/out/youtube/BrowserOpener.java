package dev.robfrank.zoom2tube.adapter.out.youtube;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Opens the sign-in address with the system's own opener. Google's library goes through AWT for this, which
 * a native binary does not have.
 */
final class BrowserOpener {

    private BrowserOpener() {
    }

    static List<String> command(String osName, String url) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            return List.of("open", url);
        }
        if (os.contains("win")) {
            return List.of("rundll32", "url.dll,FileProtocolHandler", url);
        }
        return List.of("xdg-open", url);
    }

    /** Best effort: the address is printed too, so a missing opener is not an error. */
    static boolean open(String url) {
        return open(url, command(System.getProperty("os.name", ""), url));
    }

    static boolean open(String url, List<String> command) {
        try {
            new ProcessBuilder(command).inheritIO().start();
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }
}
