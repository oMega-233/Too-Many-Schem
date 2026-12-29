package io.github.schematiclibrary.display;

/** One isolated logic timeline. Advance off the UI thread; published frame pixels are immutable. */
public interface DisplayPlayback extends AutoCloseable {
    /** Advance 1..60 game ticks, preserving processor, memory and drawing state between calls. */
    DisplayPreview.Frame advance(int ticks);

    @Override default void close() { }
}
