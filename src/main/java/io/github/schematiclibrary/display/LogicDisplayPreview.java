package io.github.schematiclibrary.display;

import io.github.mindustrysim.MschSchematic;
import io.github.schematiclibrary.schematic.BlockCatalog;
import io.github.schematiclibrary.schematic.SchematicHitTest;
import io.github.schematiclibrary.game.GameContentIcons;
import io.github.schematiclibrary.game.LogicLiterals;
import io.github.schematiclibrary.game.LogicFont;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.github.schematiclibrary.RuntimeSupport.immutableList;

/** Bounded, world-free execution of deterministic drawing programs. Never executes world actions. */
public final class LogicDisplayPreview {
    public record Limits(int instructions, int drawCommands, int displayPixels) {
        public static final Limits DEFAULT = new Limits(1_500_000, 1_000_000, 1_048_576);
        public Limits {
            if (instructions < 1 || drawCommands < 1 || displayPixels < 1)
                throw new IllegalArgumentException("Preview limits must be positive");
        }
    }
    private static final int MAX_PROGRAM = 1000, MAX_PROCESSORS = 512, GRAPHICS_BUFFER = 256;
    private static final int MAX_STARTUP_TICKS = 30_000;
    private static final int TICKS_PER_SECOND = 60;
    private static final int MEMORY_CELL_SIZE = 64, MEMORY_BANK_SIZE = 512;
    private LogicDisplayPreview() { }

    public static DisplayPreview evaluate(MschSchematic schematic) { return evaluate(schematic, Limits.DEFAULT); }

    /** A fresh timeline starts at placement, rather than at the cached startup snapshot. */
    public static DisplayPlayback openPlayback(MschSchematic schematic) throws IOException {
        var budget = new Budget(Limits.DEFAULT);
        var displays = displayModel(schematic, Limits.DEFAULT);
        var notes = new ArrayList<String>();
        var startup = new Startup(schematic, displays, budget, loadProcessors(schematic, displays, notes));
        return new DisplayPlayback() {
            private int tick;
            private long revision = -1;
            private DisplayPreview.Frame frame;
            private volatile boolean closed;

            @Override public DisplayPreview.Frame advance(int ticks) {
                if (ticks < 1 || ticks > 60) throw new IllegalArgumentException("Playback advances 1..60 ticks");
                if (closed) return frame;
                budget.reset();
                for (int i = 0; i < ticks && !closed; i++) startup.advance(tick++);
                if (frame == null || revision != startup.flushRevision) {
                    frame = DisplayPreview.Frame.capture(startup.lastFlushTick, startup.surfaces);
                    revision = startup.flushRevision;
                }
                return frame;
            }

            @Override public void close() { closed = true; }
        };
    }

    public static DisplayPreview evaluate(MschSchematic schematic, Limits limits) {
        var notes = new ArrayList<String>();
        final DisplayModel displays;
        try {
            displays = displayModel(schematic, limits);
            if (displays.screens().isEmpty()) return result(DisplayPreview.Status.NO_DISPLAYS, List.of(), notes);
        } catch (PreviewFailure error) {
            notes.add(error.getMessage());
            return result(error.status, List.of(), notes);
        } catch (IllegalArgumentException error) {
            notes.add(error.getMessage() == null ? "Invalid drawing program" : error.getMessage());
            return result(DisplayPreview.Status.UNSUPPORTED, List.of(), notes);
        }

        var budget = new Budget(limits);
        try {
            List<LoadedProcessor> processors = loadProcessors(schematic, displays, notes);
            try {
                return staticPreview(processors, displays, budget, notes);
            } catch (PreviewFailure error) {
                notes.add(error.getMessage());
                if (error.status == DisplayPreview.Status.LIMIT_REACHED) return result(error.status, List.of(), notes);
            }
            return initialPreview(schematic, displays, processors, budget, notes);
        } catch (PreviewFailure error) {
            notes.add(error.getMessage());
            return result(error.status, List.of(), notes);
        } catch (IOException | IllegalArgumentException error) {
            // A malformed saved processor config is not rescued by the startup fallback.
            notes.add(error.getMessage() == null ? "Invalid drawing program" : error.getMessage());
            return result(DisplayPreview.Status.UNSUPPORTED, List.of(), notes);
        }
    }

    private static DisplayModel displayModel(MschSchematic schematic, Limits limits) {
        var screens = DisplayLayout.build(schematic);
        var refs = new HashMap<Integer, DisplayRef>();
        long pixels = 0;
        for (var screen : screens) {
            pixels += screen.width() * screen.height();
            if (pixels > limits.displayPixels()) throw limit("Display pixel budget exceeded");
            var reference = new DisplayRef(screen.tileIndex(), screen.width(), screen.height(),
                schematic.tiles.get(screen.tileIndex()).block);
            for (int member : screen.members()) refs.put(member, reference);
        }
        return new DisplayModel(screens, refs);
    }

    /** Reads, parses and links every saved processor once per evaluation; machines are built fresh from it. */
    private static List<LoadedProcessor> loadProcessors(MschSchematic schematic, DisplayModel displays,
                                                        List<String> notes) throws IOException {
        // Enforce the shared preview/playback budget before retaining any expanded Mlog tokens.
        if (schematic.tiles.stream().filter(tile -> tile.block.endsWith("-processor")).count() > MAX_PROCESSORS)
            throw limit("Processor budget exceeded");
        var result = new ArrayList<LoadedProcessor>();
        SchematicHitTest footprints = null;
        for (int index = 0; index < schematic.tiles.size(); index++) {
            var tile = schematic.tiles.get(index);
            if (!tile.block.endsWith("-processor") || !(tile.config instanceof byte[] bytes)) continue;
            if (Thread.currentThread().isInterrupted()) throw limit("Preview cancelled");
            MschSchematic.LogicConfig config = MschSchematic.readLogicConfig(bytes);
            Program program = parse(config.code);
            int ipt = processorIpt(tile.block);
            var links = new LinkedHashMap<String, Object>();
            for (var link : config.links) {
                if (footprints == null) footprints = new SchematicHitTest(schematic, CatalogHolder.CATALOG);
                var target = footprints.logicTarget(tile, link).orElse(null);
                Object reference = null;
                if (target != null) {
                    int id = target.sourceIndex();
                    reference = displays.byTile().get(id);
                    if (reference == null) reference = new BuildingRef(id, schematic.tiles.get(id).block);
                }
                // Invalid named links stay null, but must not occupy a getlink slot.
                links.put(link.name, reference);
            }
            if (program.truncated()) notes.add(tile.block + "@" + tile.x + "," + tile.y + ": first 1000 instructions only");
            result.add(new LoadedProcessor(index, tile, program, links, ipt));
        }
        return List.copyOf(result);
    }

    private static DisplayPreview staticPreview(List<LoadedProcessor> processors, DisplayModel displays,
                                                 Budget budget, List<String> notes) {
        var machines = new ArrayList<Machine>();
        for (var processor : processors) {
            // A controller can disable a writer without issuing drawing commands itself.
            if (processor.program().instructions().stream().anyMatch(s -> s[0].equals("control")))
                throw unconfirmed("Processor control requires startup execution");
            var machine = new Machine(processor, budget);
            if (!machine.drawing) continue;
            machines.add(machine);
        }

        // Preserve the pure, deterministic three-cycle proof before considering startup execution.
        List<Flush> first = cycle(machines);
        boolean canSweep = machines.size() == 1 && displays.screens().size() > 1
            && machines.get(0).links.stream().filter(DisplayRef.class::isInstance).distinct().limit(2).count() == 2;
        if (first.isEmpty() && !canSweep) throw unconfirmed("No linked display flush was observed");
        List<Flush> second = cycle(machines);
        List<MachineState> before = machines.stream().map(Machine::state).collect(immutableList());
        List<Flush> third = cycle(machines);
        if (!first.isEmpty() && second.equals(third) && before.equals(machines.stream().map(Machine::state).collect(immutableList()))) {
            verifySharedWriters(first, second, third);
            // A one-time setup can paint one screen before handing off to the main loop.
            if (canSweep && !first.equals(second)) {
                var painted = first.stream().map(Flush::target).collect(Collectors.toSet());
                if (second.stream().anyMatch(event -> !painted.contains(event.target())))
                    first = Stream.concat(first.stream(), second.stream()).collect(immutableList());
            }
        } else if (canSweep) {
            var sweep = displaySweep(machines.get(0), before.get(0), first, second, third);
            first = sweep.initial();
            second = third = sweep.repeat();
        } else {
            throw unconfirmed("Execution has not reached a repeating static drawing cycle");
        }

        var surfaces = newSurfaces(displays);
        apply(first, surfaces, null, false);
        var frame = DisplayPreview.Frame.capture(0, surfaces);
        // Compare opaque proof colors so alpha accumulation alone does not masquerade as animation.
        surfaces = newSurfaces(displays);
        apply(first, surfaces, null, true);
        apply(second, surfaces, null, true);
        var baseline = new HashMap<Integer, DisplaySurface.Snapshot>();
        surfaces.forEach((id, surface) -> baseline.put(id, surface.snapshot()));
        apply(third, surfaces, baseline, true);
        for (var entry : surfaces.entrySet()) {
            if (!DisplaySurface.sameState(baseline.get(entry.getKey()), entry.getValue().snapshot()))
                throw unconfirmed("Display drawing state continues to change");
        }
        return result(DisplayPreview.Status.STATIC, List.of(frame), notes);
    }

    private record Sweep(List<Flush> initial, List<Flush> repeat) {}

    /** A single writer may visit one linked screen per program restart. A return to the same
     * pure machine state proves the command sequence repeats. The caller still verifies that
     * every flush in that sequence leaves the completed picture unchanged. */
    private static Sweep displaySweep(Machine writer, MachineState start,
                                      List<Flush> first, List<Flush> second, List<Flush> third) {
        var passes = new ArrayList<>(List.of(first, second, third));
        // Include a possible empty traversal when getlink reaches the out-of-bounds @links index.
        int limit = writer.links.size() + 1;
        while (!start.equals(writer.state())) {
            if (passes.size() - 2 >= limit) throw unconfirmed("Display sweep did not repeat");
            var next = new ArrayList<Flush>();
            writer.cycle(0, next);
            passes.add(next);
        }
        int period = passes.size() - 2;
        // Both initial passes may already belong to the sweep. Keep genuine setup commands
        // but paint a translucent screen only once when constructing the returned still.
        int setup = 2;
        while (setup > 0 && passes.get(setup - 1).equals(passes.get(setup - 1 + period))) setup--;
        var repeat = passes.subList(setup, setup + period).stream().flatMap(List::stream).collect(immutableList());
        if (repeat.stream().map(Flush::target).distinct().limit(2).count() < 2)
            throw unconfirmed("No repeating multi-display sweep");
        var initial = setup == 0 ? repeat :
            passes.subList(0, setup + period).stream().flatMap(List::stream).collect(immutableList());
        return new Sweep(initial, repeat);
    }

    private static DisplayPreview initialPreview(MschSchematic schematic, DisplayModel displays,
                                                   List<LoadedProcessor> processors, Budget budget, List<String> notes) {
        Startup startup = new Startup(schematic, displays, budget, processors);
        DisplayPreview initial = startup.firstFrame(notes);
        int startTick = (int)initial.frames().get(0).tick() + 1;
        // The thumbnail stops each writer at its first pass, possibly mid-tick. A probe
        // must compare complete playback ticks, never an intermediate thumbnail state.
        budget.reset();
        try {
            if (startup.clipped) {
                startup = new Startup(schematic, displays, budget, processors);
                for (int tick = 0; tick < startTick; tick++) startup.advance(tick);
            }
            var baseline = new HashMap<Integer, DisplaySurface.Snapshot>();
            startup.surfaces.forEach((id, surface) -> baseline.put(id, surface.snapshot()));
            startup.probeTargets = new HashSet<>();
            for (int tick = startTick; tick < startTick + 600; tick++) {
                startup.advance(tick);
                // Compare the visible result after all writers have run, even for short loops.
                for (int id : startup.probeTargets) {
                    if (!startup.surfaces.get(id).samePixels(baseline.get(id)))
                        return new DisplayPreview(initial.status(), initial.frames(), initial.diagnostics(), true);
                }
                startup.probeTargets.clear();
            }
        } catch (PreviewFailure | IllegalArgumentException error) {
            if (Thread.currentThread().isInterrupted()) throw error;
        }
        return initial;
    }

    private static LinkedHashMap<Integer, DisplaySurface> newSurfaces(DisplayModel displays) {
        var result = new LinkedHashMap<Integer, DisplaySurface>();
        for (var screen : displays.screens())
            result.put(screen.tileIndex(), new DisplaySurface(screen.width(), screen.height()));
        return result;
    }

    private static int processorIpt(String block) {
        return switch (block) {
            case "micro-processor" -> 2;
            case "logic-processor" -> 8;
            case "hyper-processor" -> 25;
            default -> throw unsupported("Privileged processor: " + block);
        };
    }

    private static final class CatalogHolder {
        static final BlockCatalog CATALOG = BlockCatalog.loadDefault();
    }

    private static DisplayPreview result(DisplayPreview.Status status, List<DisplayPreview.Frame> frames, List<String> notes) {
        return new DisplayPreview(status, frames, notes);
    }

    private static List<Flush> cycle(List<Machine> machines) {
        var events = new ArrayList<Flush>();
        for (int i = 0; i < machines.size(); i++) machines.get(i).cycle(i, events);
        events.sort(Comparator.comparingLong(Flush::tick).thenComparingInt(Flush::processor).thenComparingInt(Flush::step));
        return List.copyOf(events);
    }

    private static void apply(List<Flush> events, Map<Integer, DisplaySurface> surfaces,
                              Map<Integer, DisplaySurface.Snapshot> baseline, boolean opaqueProof) {
        for (Flush event : events) {
            DisplaySurface surface = surfaces.get(event.target());
            for (Command command : event.commands()) {
                double[] args = command.args();
                if (opaqueProof && command.type() == DrawOp.COLOR && ((int)args[3] & 255) != 0) {
                    args = args.clone(); args[3] = 255;
                } else if (opaqueProof && command.type() == DrawOp.COL) {
                    long rgba = Double.doubleToRawLongBits(args[0]);
                    if ((rgba & 255) != 0) { args = args.clone(); args[0] = Double.longBitsToDouble(rgba | 255); }
                }
                drawCommand(surface, command, args, surfaces);
            }
            if (baseline != null && !surface.samePixels(baseline.get(event.target())))
                throw unconfirmed("A repeating flush changes the display image (animation or unsettled drawing)");
        }
    }

    private static void drawCommand(DisplaySurface target, Command command, double[] args,
                                    Map<Integer, DisplaySurface> surfaces) {
        if (command.type() == DrawOp.IMAGE) {
            if (command.image() instanceof DisplayRef reference) {
                // Read the live raster; a snapshot would copy it and reset the source's comparison state.
                DisplaySurface source = surfaces.get(reference.index());
                if (source != null && source != target) target.drawSurface(source, args);
            } else if (command.image() instanceof ContentSymbol content) {
                target.image(GameContentIcons.image(content.name()), args);
            }
        } else if (command.image() instanceof LogicFont.Glyph glyph) {
            target.glyph(glyph.image(), args[0], args[1]);
        } else target.command(command.type().mlog, args);
    }

    /** Shared displays cannot rely on another processor's color, stroke, or transformation state. */
    private static void verifySharedWriters(List<Flush> first, List<Flush> second, List<Flush> third) {
        var writers = new HashMap<Integer, java.util.Set<Integer>>();
        for (var events : List.of(first, second, third)) for (Flush event : events)
            writers.computeIfAbsent(event.target(), ignored -> new java.util.HashSet<>()).add(event.processor());
        for (var events : List.of(first, second, third)) for (Flush event : events) {
            if (writers.get(event.target()).size() < 2) continue;
            boolean color = false, stroke = false;
            for (Command command : event.commands()) {
                switch (command.type()) {
                    case COLOR, COL -> color = true;
                    case STROKE -> stroke = true;
                    case CLEAR -> { }
                    case RECT, POLY, TRIANGLE, IMAGE, GLYPH -> { if (!color) throw unconfirmed("Shared display uses implicit color"); }
                    case LINE, LINE_RECT, LINE_POLY -> { if (!color || !stroke) throw unconfirmed("Shared display uses implicit line style"); }
                    default -> throw unconfirmed("Shared display uses persistent transformations");
                }
            }
        }
    }

    private record DisplayModel(List<DisplayLayout.Screen> screens, Map<Integer, DisplayRef> byTile) { }
    /** A saved processor read once per evaluation; Machines take fresh mutable state from it. */
    private record LoadedProcessor(int index, MschSchematic.Tile tile, Program program,
                                   Map<String, Object> links, int ipt) { }
    /** Immutable identity for a schematic building; mutable state lives in one Startup run. */
    private record BuildingRef(int tileIndex, String block) { }
    private record ProcessorRef(int tileIndex, String block) { }
    /** {@code block} is the linked tile's block name, which is what the game prints for a building. */
    private record DisplayRef(int index, int width, int height, String block) { }
    private record ContentSymbol(String name) { }
    /** Only text layout can emit a glyph. User commands must resolve before entering the buffer. */
    private enum DrawOp {
        CLEAR("clear"), COLOR("color"), COL("col"), STROKE("stroke"), LINE("line"), RECT("rect"),
        LINE_RECT("lineRect"), POLY("poly"), LINE_POLY("linePoly"), TRIANGLE("triangle"), IMAGE("image"),
        TRANSLATE("translate"), SCALE("scale"), ROTATE("rotate"), RESET("reset"), PRINT("print"), GLYPH(null);

        final String mlog;
        DrawOp(String mlog) { this.mlog = mlog; }

        private static final Map<String, DrawOp> BY_NAME = Map.copyOf(Arrays.stream(values())
            .filter(op -> op.mlog != null).collect(Collectors.toMap(op -> op.mlog, op -> op)));

        static DrawOp parse(String name) {
            var op = BY_NAME.get(name);
            if (op == null) throw unsupported("Unsupported display command: " + name);
            return op;
        }
    }

    private record Command(DrawOp type, double[] args, Object image) {
        @Override public boolean equals(Object other) { return other instanceof Command c && type.equals(c.type) && Arrays.equals(args, c.args) && Objects.equals(image, c.image); }
        @Override public int hashCode() { return Objects.hash(type, Arrays.hashCode(args), image); }
    }
    private record Flush(long tick, int processor, int step, int target, List<Command> commands) { }
    private record Program(List<String[]> instructions, Map<String, Integer> labels, boolean truncated) { }
    private record MachineState(int pc, boolean stopped, Map<String, Object> variables, List<Command> buffer, String text) { }

    private static final class Budget {
        final Limits limits;
        int instructions, commands;
        Budget(Limits limits) { this.limits = limits; }
        void reset() { instructions = 0; commands = 0; }
        void step() {
            if (++instructions > limits.instructions() || Thread.currentThread().isInterrupted()) throw limit("Instruction budget exceeded or preview cancelled");
        }
        void draw() { if (++commands > limits.drawCommands()) throw limit("Draw command budget exceeded"); }
    }

    /** A short source-order processor schedule, with no map, units, or world actions. */
    private static final class Startup {
        final LinkedHashMap<Integer, DisplaySurface> surfaces;
        final List<Machine> machines = new ArrayList<>();
        final Map<Integer, Machine> processorsByTile = new HashMap<>();
        final Map<Integer, Object[]> memories = new HashMap<>();
        final Map<Integer, Boolean> switches = new HashMap<>();
        boolean clipped;
        HashSet<Integer> probeTargets;
        long flushRevision;
        int lastFlushTick;

        Startup(MschSchematic schematic, DisplayModel displays, Budget budget,
                List<LoadedProcessor> processors) {
            this.surfaces = newSurfaces(displays);

            for (int index = 0; index < schematic.tiles.size(); index++) {
                var tile = schematic.tiles.get(index);
                if (tile.block.equals("memory-cell")) memories.put(index, zeroMemory(MEMORY_CELL_SIZE));
                else if (tile.block.equals("memory-bank")) memories.put(index, zeroMemory(MEMORY_BANK_SIZE));
                else if (tile.block.equals("switch")) switches.put(index, tile.config instanceof Boolean value && value);
            }
            for (var processor : processors) {
                Machine machine = new Machine(processor, budget);
                machines.add(machine);
                processorsByTile.put(processor.index(), machine);
            }
        }

        void advance(int tick) {
            for (Machine machine : machines) machine.advance(this, tick, false);
        }

        DisplayPreview firstFrame(List<String> notes) {
            List<Machine> writers = machines.stream().filter(machine -> machine.drawing).collect(immutableList());
            if (writers.isEmpty()) throw unconfirmed("No processor can flush drawing commands to a linked display");
            for (int tick = 0; tick < MAX_STARTUP_TICKS; tick++) {
                // Waiting processors may advance thousands of ticks without spending instructions.
                if (Thread.currentThread().isInterrupted()) throw limit("Preview cancelled");
                for (Machine machine : machines) machine.advance(this, tick, true);
                boolean settled = true;
                for (Machine machine : machines) {
                    if (machine.stopped || machine.startupDone || !machine.enabled) continue;
                    // Helpers can release a waiting or disabled writer. Once a display has
                    // flushed, only enabled writers can hold back publication of the still.
                    if (flushRevision > 0 && !machine.drawing) continue;
                    settled = false;
                    break;
                }
                if (settled) {
                    List<Machine> enabledWriters = writers.stream().filter(machine -> machine.enabled).collect(immutableList());
                    if (enabledWriters.stream().anyMatch(machine -> !machine.displayFlushed))
                        throw unconfirmed("A drawing processor ended its first pass without flushing to a linked display");
                    if (flushRevision == 0) throw unconfirmed("No linked display flush was observed");
                    return result(DisplayPreview.Status.INITIAL_FRAME,
                        List.of(DisplayPreview.Frame.capture(tick, surfaces)), notes);
                }
            }
            if (flushRevision == 0) throw unconfirmed("No linked display flush was observed during startup");
            throw limit("Startup tick budget exceeded before every drawing processor completed its first pass");
        }

        /** Senses a non-display target; display sizes are handled by {@link #displaySensor}. */
        Object sensor(Object target, String property) {
            int index = target instanceof BuildingRef building ? building.tileIndex()
                : target instanceof ProcessorRef processor ? processor.tileIndex() : -1;
            if (index < 0) throw unsupported("Sensor target is missing or unresolved");
            if (property.equals("@memoryCapacity") && memories.containsKey(index))
                return (double)memories.get(index).length;
            if (!property.equals("@enabled")) throw unsupported("External or unknown sensor: " + property);
            if (switches.containsKey(index)) return switches.get(index) ? 1d : 0d;
            Machine processor = processorsByTile.get(index);
            if (processor != null) return processor.enabled ? 1d : 0d;
            throw unsupported("@enabled is only modeled for local switches and processors");
        }

        void control(Object target, boolean enabled) {
            int index = target instanceof BuildingRef building ? building.tileIndex()
                : target instanceof ProcessorRef processor ? processor.tileIndex() : -1;
            if (index < 0) throw unsupported("Control target is missing or unresolved");
            if (switches.containsKey(index)) {
                switches.put(index, enabled);
                return;
            }
            Machine processor = processorsByTile.get(index);
            if (processor != null) {
                processor.enabled = enabled;
                return;
            }
            throw unsupported("Only local switch and processor enable control is modeled");
        }

        Object[] memory(Object target) {
            int index = target instanceof BuildingRef building ? building.tileIndex() : -1;
            Object[] cells = memories.get(index);
            if (cells == null) throw unsupported("Read/write target is not a linked local memory cell or bank");
            return cells;
        }

        /** Called after a taken branch; parks `read seq cell; jump 0 notEqual seq N` until the cell changes. */
        boolean tryParkSequenceGuard(Machine machine) {
            if (machine.pc != 0 || machine.program.instructions().size() < 2) return false;
            String[] read = machine.program.instructions().get(0);
            String[] jump = machine.program.instructions().get(1);
            if (read.length != 4 || !read[0].equals("read") || jump.length != 5 || !jump[0].equals("jump")
                || !jump[1].equals("0") || !jump[2].equals("notEqual") || !jump[3].equals(read[1])) return false;
            Object target = machine.value(read[2], this, machine.currentTick);
            if (!(target instanceof BuildingRef building) || !memories.containsKey(building.tileIndex())) return false;
            Object[] cells = memory(target);
            int address = (int)machine.number(read[3], this, machine.currentTick);
            Object expected = machine.value(jump[4], this, machine.currentTick);
            if (address < 0 || address >= cells.length || !condition("notEqual", cells[address], expected)) return false;
            machine.parkedCell = building.tileIndex();
            machine.parkedAddress = address;
            machine.parkedExpected = expected;
            return true;
        }

        boolean guardReady(Machine machine) {
            Object[] cells = memories.get(machine.parkedCell);
            return cells == null || machine.parkedAddress < 0 || machine.parkedAddress >= cells.length
                || condition("equal", cells[machine.parkedAddress], machine.parkedExpected);
        }

        /** Draws a non-empty buffer; the caller clears the buffer for every drawflush. */
        void flush(Machine machine, DisplayRef display) {
            DisplaySurface surface = surfaces.get(display.index());
            for (Command command : machine.buffer) drawCommand(surface, command, command.args(), surfaces);
            machine.displayFlushed = true;
            if (probeTargets != null) probeTargets.add(display.index());
            flushRevision++;
            lastFlushTick = machine.currentTick;
        }

        private static Object[] zeroMemory(int size) {
            Object[] values = new Object[size];
            Arrays.fill(values, 0d);
            return values;
        }
    }

    private static final class Machine {
        final Program program;
        private static final Object UNASSIGNED = new Object();
        final Map<String, Object> variables = new HashMap<>();
        // Pure literals are reused across ticks, but never become part of the machine state.
        final Map<String, Double> numbers = new HashMap<>();
        final java.util.Set<String> constantLinks;
        final List<Object> links;
        final ArrayList<Command> buffer = new ArrayList<>();
        final int ipt;
        final Budget budget;
        final int tileIndex;
        final ProcessorRef self;
        final double sourceX, sourceY;
        final boolean drawing;
        final boolean textDrawing;
        final StringBuilder text = new StringBuilder();
        final Random random;
        int pc;
        boolean stopped;
        boolean enabled = true;
        boolean startupDone;
        boolean displayFlushed;
        int currentTick;
        int resumeTick;
        int parkedCell = -1, parkedAddress;
        Object parkedExpected;
        Machine(LoadedProcessor processor, Budget budget) {
            Map<String, Object> links = processor.links();
            MschSchematic.Tile tile = processor.tile();
            this.program = processor.program();
            this.links = links.values().stream().filter(Objects::nonNull).collect(immutableList());
            this.ipt = processor.ipt(); this.budget = budget;
            this.tileIndex = processor.index();
            this.self = new ProcessorRef(tileIndex, tile.block);
            this.startupDone = program.instructions().isEmpty();
            BlockCatalog.Block block = CatalogHolder.CATALOG.require(tile.block);
            this.sourceX = (2d * tile.x + block.centerOffsetX2()) / 2d;
            this.sourceY = (2d * tile.y + block.centerOffsetY2()) / 2d;
            this.drawing = program.instructions().stream().anyMatch(s -> s[0].equals("draw") || s[0].equals("drawflush"))
                && links.values().stream().anyMatch(DisplayRef.class::isInstance);
            this.textDrawing = program.instructions().stream().anyMatch(s -> s.length > 1 && s[0].equals("draw") && s[1].equals("print"));
            this.random = new Random(0x534348454d415449L ^ tileIndex);
            this.constantLinks = links.entrySet().stream().filter(e -> e.getValue() != null)
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
            variables.putAll(links);
        }
        MachineState state() { return new MachineState(pc, stopped, java.util.Collections.unmodifiableMap(new HashMap<>(variables)), List.copyOf(buffer), text.toString()); }

        /** One pass of the pure static proof: from pc to the program end, recording each flush. */
        void cycle(int processor, List<Flush> events) {
            if (stopped || program.instructions().isEmpty()) return;
            int step = 0;
            do {
                budget.step();
                execute(program.instructions().get(pc++), null, 0, processor, step++, events);
                wrapProgramCounter();
            } while (!stopped && pc != 0);
        }

        void advance(Startup startup, int tick, boolean firstPass) {
            currentTick = tick;
            if (stopped || !enabled || resumeTick > tick || program.instructions().isEmpty()) return;
            if (firstPass && startupDone) {
                startup.clipped = true;
                return;
            }
            if (parkedCell >= 0) {
                if (!startup.guardReady(this)) return;
                parkedCell = -1;
            }
            int executed = 0;
            while (executed < ipt && !stopped) {
                budget.step();
                String[] args = program.instructions().get(pc++);
                executed++;
                boolean branchTaken = execute(args, startup, tick, -1, -1, null);
                wrapProgramCounter();
                // Only a flushed writer can freeze at a traversal boundary. Helpers keep
                // their normal playback schedule until the writers have a frame.
                if (firstPass && drawing && displayFlushed && (pc == 0 || resumeTick > tick)) {
                    startupDone = true;
                    if (executed < ipt && !stopped && resumeTick <= tick) startup.clipped = true;
                    break;
                }
                if (branchTaken && startup.tryParkSequenceGuard(this)) break;
                if (args[0].equals("wait")) break;
            }
        }

        /**
         * Runs one instruction and returns whether a jump was taken. {@code startup == null} is the pure
         * static proof: time, {@code @this}, random, memory, control, wait and non-display sensors are
         * rejected there, and each non-empty flush is recorded in {@code events} at its step.
         */
        private boolean execute(String[] args, Startup startup, int tick, int processor, int step, List<Flush> events) {
            switch (args[0]) {
                case "noop" -> count(args, 1);
                case "print" -> { count(args, 2); if (textDrawing) appendText(value(args[1], startup, tick), false); }
                case "printchar" -> { count(args, 2); if (textDrawing) appendText(value(args[1], startup, tick), true); }
                case "printflush" -> { count(args, 2); text.setLength(0); }
                case "end" -> { count(args, 1); pc = 0; }
                case "stop" -> { count(args, 1); stopped = true; }
                case "wait" -> {
                    world(startup, args[0]);
                    count(args, 2);
                    double seconds = number(args[1], startup, tick);
                    if (!Double.isFinite(seconds)) throw unsupported("Invalid wait duration");
                    int ticks = (int)Math.min(MAX_STARTUP_TICKS + 1L,
                        Math.max(1d, Math.ceil(Math.max(0d, seconds) * TICKS_PER_SECOND)));
                    resumeTick = tick + ticks;
                }
                case "set" -> { count(args, 3); assign(args[1], value(args[2], startup, tick)); }
                case "op" -> {
                    count(args, 5);
                    if (List.of("equal", "notEqual", "strictEqual").contains(args[1]))
                        assign(args[2], condition(args[1], value(args[3], startup, tick), value(args[4], startup, tick)) ? 1d : 0d);
                    else assign(args[2], operation(args[1], number(args[3], startup, tick),
                        number(args[4], startup, tick), startup == null ? null : random));
                }
                case "packcolor" -> {
                    count(args, 6);
                    long rgba = 0;
                    for (int i = 2; i < 6; i++) rgba = (rgba << 8)
                        | (int)(Math.max(0, Math.min(1, number(args[i], startup, tick))) * 255);
                    assign(args[1], Double.longBitsToDouble(rgba));
                }
                case "getlink" -> {
                    count(args, 3);
                    int index = (int)number(args[2], startup, tick);
                    assign(args[1], index >= 0 && index < links.size() ? links.get(index) : null);
                }
                case "sensor" -> {
                    count(args, 4);
                    Object target = value(args[2], startup, tick);
                    if (target instanceof DisplayRef display) assign(args[1], displaySensor(display, args[3]));
                    else if (startup == null) throw unsupported("Sensor target is not a display");
                    else assign(args[1], startup.sensor(target, args[3]));
                }
                case "read" -> {
                    Startup world = world(startup, args[0]);
                    count(args, 4);
                    Object[] cells = world.memory(value(args[2], startup, tick));
                    int address = (int)number(args[3], startup, tick);
                    assign(args[1], address < 0 || address >= cells.length ? null : cells[address]);
                }
                case "write" -> {
                    Startup world = world(startup, args[0]);
                    count(args, 4);
                    Object[] cells = world.memory(value(args[2], startup, tick));
                    int address = (int)number(args[3], startup, tick);
                    if (address >= 0 && address < cells.length) cells[address] = value(args[1], startup, tick);
                }
                case "control" -> {
                    Startup world = world(startup, args[0]);
                    count(args, 7);
                    if (!args[1].equals("enabled")) throw unsupported("Unsupported local control: " + args[1]);
                    world.control(value(args[2], startup, tick), number(args[3], startup, tick) != 0d);
                }
                case "jump" -> {
                    count(args, 5);
                    if (args[2].equals("always") || condition(args[2], value(args[3], startup, tick), value(args[4], startup, tick))) {
                        Integer label = program.labels().get(args[1]);
                        if (label != null) pc = label;
                        else try { int address = Integer.parseInt(args[1]); if (address != -1) pc = address; }
                        catch (NumberFormatException error) { throw unsupported("Undefined jump label: " + args[1]); }
                        return true;
                    }
                }
                case "draw" -> queueDrawing(args, startup, tick);
                case "drawflush" -> {
                    count(args, 2);
                    if (value(args[1], startup, tick) instanceof DisplayRef display && !buffer.isEmpty()) {
                        if (startup != null) startup.flush(this, display);
                        else events.add(new Flush(step / ipt, processor, step, display.index(), List.copyOf(buffer)));
                    }
                    buffer.clear(); // The game also clears when the target is invalid.
                }
                default -> throw unsupported("Unsupported or world-dependent instruction: " + args[0]);
            }
            return false;
        }

        private static Startup world(Startup startup, String instruction) {
            if (startup == null) throw unsupported("Unsupported or world-dependent instruction: " + instruction);
            return startup;
        }

        private void wrapProgramCounter() {
            if (pc < 0 || pc >= program.instructions().size()) pc = 0;
        }

        private void queueDrawing(String[] args, Startup startup, int tick) {
            if (args.length < 2 || args.length > 8) throw unsupported("Invalid draw operands");
            DrawOp op = DrawOp.parse(args[1]);
            budget.draw();
            if (buffer.size() >= GRAPHICS_BUFFER) return;
            double[] values = new double[6];
            Object image = null;
            for (int i = 0; i < values.length; i++) {
                Object value = i + 2 < args.length ? value(args[i + 2], startup, tick) : 0d;
                if (op == DrawOp.IMAGE && i == 2) {
                    image = value instanceof ContentSymbol || value instanceof DisplayRef ? value : null;
                } else values[i] = numeric(value);
            }
            if (op == DrawOp.PRINT) {
                queueText(values);
            } else {
                if (op == DrawOp.COLOR && (args.length <= 5 || args[5].equals("0"))) values[3] = 255;
                buffer.add(new Command(op, values, image));
            }
        }

        /** PrintI/PrintCharI: printchar appends only numbers and content icons. */
        private void appendText(Object value, boolean character) {
            if (text.length() >= 400) return;
            String next;
            if (character) {
                Integer codepoint = value instanceof ContentSymbol content ? GameContentIcons.codePoint(content.name()) : null;
                if (codepoint != null) next = String.valueOf((char)(int)codepoint);
                else if (value instanceof Number number) next = String.valueOf((char)(int)Math.floor(number.doubleValue()));
                else return;
            } else next = printedText(value);
            text.append(next, 0, Math.min(next.length(), 400 - text.length()));
        }

        private void queueText(double[] args) {
            for (var glyph : LogicTextLayout.layout(text.toString(), (int)args[0], (int)args[1],
                    (int)args[2], GRAPHICS_BUFFER - buffer.size())) {
                budget.draw();
                buffer.add(new Command(DrawOp.GLYPH, new double[]{glyph.x(), glyph.y()}, glyph.source()));
            }
            text.setLength(0);
        }

        void assign(String name, Object value) {
            if (name.equals("@counter")) { if (value instanceof Number) pc = (int)numeric(value); return; }
            if (name.startsWith("@") && !name.equals("@author") && !name.equals("@version"))
                throw unsupported("Cannot write global " + name);
            if (constantLinks.contains(name)) return;
            if (value instanceof Number n && !Double.isFinite(n.doubleValue())) value = null;
            variables.put(name, value);
        }

        /** LAssembler.var: an unassigned name, or any token that is not a literal, is a null variable. */
        Object value(String token, Startup startup, int tick) {
            Object assigned = variables.getOrDefault(token, UNASSIGNED);
            if (assigned != UNASSIGNED) return assigned;
            if (!token.startsWith("@")) {
                if (token.length() > 1 && token.startsWith("\"") && token.endsWith("\""))
                    return LogicLiterals.unescape(token.substring(1, token.length() - 1));
                return switch (token) {
                    case "null" -> null;
                    case "true" -> 1d;
                    case "false" -> 0d;
                    default -> numbers.computeIfAbsent(token, LogicLiterals::number);
                };
            }
            return switch (token) {
                case "@counter" -> (double)pc;
                case "@pi" -> Math.PI;
                case "@e" -> Math.E;
                case "@degToRad" -> Math.PI / 180;
                case "@radToDeg" -> 180 / Math.PI;
                case "@links" -> (double)links.size();
                case "@ipt" -> (double)ipt;
                case "@time" -> startupOnly(startup, token, tick * 1000d / TICKS_PER_SECOND);
                case "@tick" -> startupOnly(startup, token, (double)tick);
                case "@second" -> startupOnly(startup, token, tick / (double)TICKS_PER_SECOND);
                case "@minute" -> startupOnly(startup, token, tick / (60d * TICKS_PER_SECOND));
                case "@this" -> startupOnly(startup, token, self);
                case "@thisx" -> startupOnly(startup, token, sourceX);
                case "@thisy" -> startupOnly(startup, token, sourceY);
                default -> {
                    Object constant = gameConstant(token);
                    if (constant != null) yield constant;
                    if (!token.equals("@author") && !token.equals("@version"))
                        throw unsupported("External or unknown global: " + token);
                    yield null;
                }
            };
        }

        /** Time and processor identity are outside the static proof. */
        private static Object startupOnly(Startup startup, String token, Object value) {
            if (startup == null) throw unsupported("External or unknown global: " + token);
            return value;
        }

        double number(String token, Startup startup, int tick) { return numeric(value(token, startup, tick)); }
    }

    private static double displaySensor(DisplayRef display, String property) {
        return switch (property) {
            case "@displayWidth" -> display.width();
            case "@displayHeight" -> display.height();
            default -> throw unsupported("Unsupported display sensor: " + property);
        };
    }

    /** PrintI.toString: buildings print their block name and other objects "[object]". */
    private static String printedText(Object value) {
        if (value == null) return "null";
        if (value instanceof String string) return string;
        if (value instanceof ContentSymbol content) return content.name();
        if (value instanceof Number number) {
            double numeric = number.doubleValue();
            return Math.abs(numeric - Math.round(numeric)) < .00001d ? Long.toString(Math.round(numeric)) : String.valueOf(numeric);
        }
        if (value instanceof BuildingRef building) return building.block();
        if (value instanceof ProcessorRef processor) return processor.block();
        if (value instanceof DisplayRef display) return display.block();
        return "[object]";
    }

    private static Object gameConstant(String token) {
        return switch (token) {
            case "@center" -> 1d;
            case "@top" -> 2d;
            case "@bottom" -> 4d;
            case "@left" -> 8d;
            case "@right" -> 16d;
            case "@topLeft" -> 10d;
            case "@topRight" -> 18d;
            case "@bottomLeft" -> 12d;
            case "@bottomRight" -> 20d;
            default -> token.startsWith("@") && GameContentIcons.codePoint(token.substring(1)) != null
                ? new ContentSymbol(token.substring(1)) : null;
        };
    }

    private static double numeric(Object value) {
        return value instanceof Number number ? number.doubleValue() : value == null ? 0d : 1d;
    }
    private static boolean condition(String kind, Object a, Object b) {
        double x = numeric(a), y = numeric(b);
        boolean bothObjects = !(a instanceof Number) && !(b instanceof Number);
        return switch (kind) {
            case "equal" -> bothObjects ? Objects.equals(a, b) : Math.abs(x - y) < .000001;
            case "notEqual" -> !condition("equal", a, b);
            case "strictEqual" -> bothObjects ? Objects.equals(a, b)
                : a instanceof Number && b instanceof Number && x == y;
            case "lessThan" -> x < y;
            case "lessThanEq" -> x <= y;
            case "greaterThan" -> x > y;
            case "greaterThanEq" -> x >= y;
            default -> throw unsupported("Unsupported jump condition: " + kind);
        };
    }
    private static double operation(String op, double a, double b, Random random) {
        double value = switch (op) {
            case "add" -> a + b; case "sub" -> a - b; case "mul" -> a * b; case "div" -> a / b;
            case "idiv" -> Math.floor(a / b); case "mod" -> a % b; case "emod" -> ((a % b) + b) % b;
            case "pow" -> Math.pow(a, b); case "min" -> Math.min(a, b); case "max" -> Math.max(a, b);
            case "rand" -> {
                if (random == null) throw unsupported("Random drawing is not part of the static proof");
                double low = Math.min(a, b), high = Math.max(a, b);
                yield low + random.nextDouble() * (high - low);
            }
            case "equal" -> Math.abs(a - b) < .000001 ? 1 : 0; case "notEqual" -> Math.abs(a - b) >= .000001 ? 1 : 0;
            case "lessThan" -> a < b ? 1 : 0; case "lessThanEq" -> a <= b ? 1 : 0;
            case "greaterThan" -> a > b ? 1 : 0; case "greaterThanEq" -> a >= b ? 1 : 0;
            case "land" -> a != 0 && b != 0 ? 1 : 0;
            case "shl" -> (long)a << (long)b; case "shr" -> (long)a >> (long)b; case "ushr" -> (long)a >>> (long)b;
            case "and" -> (long)a & (long)b; case "or" -> (long)a | (long)b; case "xor" -> (long)a ^ (long)b; case "not" -> ~(long)a;
            case "abs" -> Math.abs(a); case "sign" -> Math.signum(a); case "floor" -> Math.floor(a); case "ceil" -> Math.ceil(a);
            case "round" -> Math.round(a); case "sqrt" -> Math.sqrt(a); case "log" -> Math.log(a); case "log10" -> Math.log10(a); case "logn" -> Math.log(a) / Math.log(b);
            case "sin" -> Math.sin(Math.toRadians(a)); case "cos" -> Math.cos(Math.toRadians(a)); case "tan" -> Math.tan(Math.toRadians(a));
            case "asin" -> Math.toDegrees(Math.asin(a)); case "acos" -> Math.toDegrees(Math.acos(a)); case "atan" -> Math.toDegrees(Math.atan(a));
            case "len", "dst" -> Math.hypot(a, b); case "angle", "atan2" -> (Math.toDegrees(Math.atan2(b, a)) + 360) % 360;
            default -> throw unsupported("Unsupported or random operation: " + op);
        };
        return value;
    }

    private static Program parse(String source) {
        var instructions = new ArrayList<String[]>();
        var labels = new HashMap<String, Integer>();
        var statement = new ArrayList<String>();
        var token = new StringBuilder();
        boolean quoted = false, escaped = false, comment = false;
        source = source.replace('\r', '\n');
        for (int i = 0; i <= source.length(); i++) {
            char c = i == source.length() ? '\n' : source.charAt(i);
            if (comment && c != '\n') continue;
            if (quoted) {
                token.append(c);
                if (c == '\n') throw unsupported("Unterminated string");
                if (c == '"' && !escaped) quoted = false;
                escaped = c == '\\' && !escaped;
                continue;
            }
            if (c == '"') { quoted = true; token.append(c); continue; }
            if (c == '#') comment = true;
            boolean end = c == '\n' || c == ';';
            if (Character.isWhitespace(c) || end || comment) {
                if (token.length() != 0) { statement.add(token.toString()); token.setLength(0); }
                if (end) {
                    comment = false;
                    if (statement.size() == 1 && statement.get(0).endsWith(":")) {
                        String label = statement.get(0);
                        if (labels.put(label.substring(0, label.length() - 1), instructions.size()) != null)
                            throw unsupported("Duplicate jump label");
                    } else if (!statement.isEmpty()) {
                        if (statement.size() > 16) throw unsupported("Too many instruction operands");
                        instructions.add(statement.toArray(new String[0]));
                        if (instructions.size() == MAX_PROGRAM) return new Program(List.copyOf(instructions), Map.copyOf(labels), i < source.length() - 1);
                    }
                    statement.clear();
                }
            } else token.append(c);
        }
        return new Program(List.copyOf(instructions), Map.copyOf(labels), false);
    }
    private static void count(String[] args, int expected) { if (args.length != expected) throw unsupported("Invalid operands for " + args[0]); }
    private static PreviewFailure unsupported(String message) { return new PreviewFailure(DisplayPreview.Status.UNSUPPORTED, message); }
    private static PreviewFailure unconfirmed(String message) { return new PreviewFailure(DisplayPreview.Status.UNCONFIRMED, message); }
    private static PreviewFailure limit(String message) { return new PreviewFailure(DisplayPreview.Status.LIMIT_REACHED, message); }
    private static final class PreviewFailure extends RuntimeException {
        final DisplayPreview.Status status;
        PreviewFailure(DisplayPreview.Status status, String message) { super(message); this.status = status; }
    }
}
