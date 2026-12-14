package dev.robfrank.zoom2tube.adapter.in.cli;

import dev.robfrank.zoom2tube.port.in.ShowStatus;
import dev.robfrank.zoom2tube.port.in.SyncRecordings;

/** What the command line needs for a profile; wired in bootstrap. */
public interface ProfileServices {

    SyncRecordings sync(String profile);

    ShowStatus status(String profile);

    /** Signs in to YouTube and returns the channel id. */
    String authorize(String profile);
}
