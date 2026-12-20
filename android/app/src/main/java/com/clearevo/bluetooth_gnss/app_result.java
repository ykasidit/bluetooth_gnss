package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

/** The answer to one app_call, given once (as Flutter's MethodChannel.Result). */
public interface app_result {
    void success(@Nullable Object value);

    void error(String code, @Nullable String message, @Nullable Object details);

    void notImplemented();
}
