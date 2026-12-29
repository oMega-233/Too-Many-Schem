package io.github.schematiclibrary.display;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Worker result. Screen keys are the first member's original schematic tile index. */
public record DisplayPreview(Status status, List<Frame> frames, List<String> diagnostics, boolean animated) {
    public enum Status { NO_DISPLAYS, STATIC, INITIAL_FRAME, UNCONFIRMED, UNSUPPORTED, LIMIT_REACHED }

    public DisplayPreview(Status status, List<Frame> frames, List<String> diagnostics) {
        this(status, frames, diagnostics, false);
    }

    public DisplayPreview {
        frames = List.copyOf(frames);
        diagnostics = List.copyOf(diagnostics);
    }

    public record Frame(long tick, Map<Integer, Pixels> screens) {
        public Frame { screens = Map.copyOf(screens); }

        static Frame capture(long tick, Map<Integer, DisplaySurface> surfaces) {
            var images = new LinkedHashMap<Integer, Pixels>();
            surfaces.forEach((id, surface) -> images.put(id, surface.framePixels()));
            return new Frame(tick, images);
        }

        public int bytes() {
            int count = 0;
            for (Pixels screen : screens.values()) count += screen.width() * screen.height() * 4;
            return count;
        }
    }

    public Map<Integer, Pixels> renderScreens() {
        return frames.isEmpty() ? Map.of() : frames.getFirst().screens();
    }
}
