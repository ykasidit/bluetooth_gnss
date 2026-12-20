package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.util.Map;

/**
 * One call of the app's screen to Java: a method name and its arguments, as Flutter's MethodCall
 * gives them (a Map, a List, a boxed value or null). The seam between app_calls and its hosts.
 */
public final class app_call {
    public final String method;
    public final @Nullable Object args;

    public app_call(String method, @Nullable Object args) {
        this.method = method;
        this.args = args;
    }

    /** The whole argument, cast by the caller (as MethodCall.arguments()). */
    @SuppressWarnings({"unchecked", "TypeParameterUnusedInFormals"})
    public <T> @Nullable T arguments() {
        return (T) args;
    }

    /** One value of a Map argument, null when there is none; any other argument throws (as MethodCall.argument). */
    @SuppressWarnings({"unchecked", "TypeParameterUnusedInFormals"})
    public <T> @Nullable T argument(String key) {
        if (args == null)
            return null;
        if (args instanceof Map)
            return (T) ((Map<?, ?>) args).get(key);
        throw new ClassCastException("the arguments are not a map");
    }
}
