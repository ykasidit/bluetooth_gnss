package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

/** One event stream to the screen (engine, settings or compass), as Flutter's EventChannel.EventSink. */
public interface app_sink {
    void success(@Nullable Object event);
}
