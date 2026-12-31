package io.github.schematiclibrary;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collector;
import java.util.stream.Collectors;

/** JDK conveniences shared by the desktop VM and Android 8+. */
public final class RuntimeSupport {
    private RuntimeSupport() {}

    public static <T> Collector<T, ?, List<T>> immutableList() {
        return Collectors.collectingAndThen(Collectors.toList(), Collections::unmodifiableList);
    }

    public static ThreadFactory threads(String name, int priority) {
        var sequence = new AtomicInteger();
        return action -> {
            var thread = new Thread(action, name + "-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            thread.setPriority(priority);
            return thread;
        };
    }

    public static String hex(byte[] bytes) {
        String digits = "0123456789abcdef";
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = digits.charAt((bytes[i] & 255) >>> 4);
            result[i * 2 + 1] = digits.charAt(bytes[i] & 15);
        }
        return new String(result);
    }
}
