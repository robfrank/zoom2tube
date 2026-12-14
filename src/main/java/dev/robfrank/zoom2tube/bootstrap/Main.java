package dev.robfrank.zoom2tube.bootstrap;

import dev.robfrank.zoom2tube.adapter.in.cli.Cli;
import java.io.PrintWriter;
import java.nio.file.Path;

public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        String custom = System.getenv("ZOOM2TUBE_HOME");
        Path home = custom != null && !custom.isBlank()
                ? Path.of(custom)
                : Path.of(System.getProperty("user.home"), ".config", "zoom2tube");
        System.exit(Cli.run(new DefaultProfileServices(home, System.getenv()),
                new PrintWriter(System.out, true), new PrintWriter(System.err, true), args));
    }
}
