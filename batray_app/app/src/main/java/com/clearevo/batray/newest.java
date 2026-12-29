package com.clearevo.batray;

/** The newest value of something one thread writes and others read; never null (AtomicReference may be, to NullAway). */
final class newest<T> {
    private volatile T value;

    newest(T value) {
        this.value = value;
    }

    T get() {
        return value;
    }

    void set(T value) {
        this.value = value;
    }
}
