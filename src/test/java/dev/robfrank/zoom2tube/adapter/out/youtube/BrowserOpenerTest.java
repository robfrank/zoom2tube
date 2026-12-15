package dev.robfrank.zoom2tube.adapter.out.youtube;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class BrowserOpenerTest {

    private static final String URL = "https://accounts.google.com/o/oauth2/auth?a=1&b=2";

    @Test
    void usesTheSystemOpenerWithoutAShell() {
        assertThat(BrowserOpener.command("Mac OS X", URL)).isEqualTo(List.of("open", URL));
        assertThat(BrowserOpener.command("Windows 11", URL))
                .isEqualTo(List.of("rundll32", "url.dll,FileProtocolHandler", URL));
        assertThat(BrowserOpener.command("Linux", URL)).isEqualTo(List.of("xdg-open", URL));
        assertThat(BrowserOpener.command("FreeBSD", URL)).isEqualTo(List.of("xdg-open", URL));
    }

    @Test
    void failingToOpenIsNotAnError() {
        // No opener may exist on a server or in a container; the address is printed anyway.
        assertThat(BrowserOpener.open(URL, List.of("zoom2tube-no-such-program", URL))).isFalse();
    }
}
