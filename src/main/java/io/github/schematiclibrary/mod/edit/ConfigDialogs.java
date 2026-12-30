package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Font;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.actions.Actions;
import arc.scene.ui.ButtonGroup;
import arc.scene.ui.Dialog;
import arc.scene.ui.ImageButton;
import arc.scene.ui.ScrollPane;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.TextArea;
import arc.scene.ui.TextField;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.Scl;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Reflect;
import io.github.mindustrysim.MschSchematic.ContentRef;
import io.github.mindustrysim.MschSchematic.LogicConfig;
import io.github.schematiclibrary.mod.Dialogs;
import io.github.schematiclibrary.mod.inspect.ReadOnlyConfig;
import mindustry.Vars;
import mindustry.ctype.ContentType;
import mindustry.ctype.MappableContent;
import mindustry.ctype.UnlockableContent;
import mindustry.game.Schematic;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.ui.dialogs.SchematicsDialog;
import mindustry.world.Block;
import mindustry.world.blocks.defense.Door;
import mindustry.world.blocks.defense.TargetDummy;
import mindustry.world.blocks.logic.CanvasBlock;
import mindustry.world.blocks.logic.LogicBlock;
import mindustry.world.blocks.logic.MessageBlock;
import mindustry.world.blocks.logic.SwitchBlock;
import mindustry.world.blocks.payloads.Constructor;
import mindustry.world.blocks.payloads.PayloadRouter;
import mindustry.world.blocks.payloads.PayloadSource;
import mindustry.world.blocks.power.LightBlock;
import mindustry.world.blocks.units.Reconstructor;
import mindustry.world.blocks.units.UnitFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static io.github.schematiclibrary.mod.edit.NativeLayout.block;

final class ConfigDialogs {
    private final Details view;
    ConfigDialogs(Details view) { this.view = view; }
    private String t(String en, String zh) { return view.t(en, zh); }

    private final Table controls = new Table();
    private final Vec2 anchor = new Vec2();
    private Piece selected;
    private Dialog inspector;
    private final Map<Block, Float> scroll = new HashMap<>();

    void closeInspector() {
        if (inspector != null) {
            inspector.remove();
            inspector = null;
        }
    }

    /** DesktopInput dispatches tileTapped on the select press. Only unhandled presses can pan. */
    boolean press(Piece target) {
        Piece source = view.canvas.linking;
        if (target == null) {
            if (source == null) return false;
            view.canvas.cancel();
            return true;
        }
        if (source != null) {
            if (view.editable) {
                Piece tapped = target;
                Connections.Tap[] result = new Connections.Tap[1];
                if (!view.change(() -> result[0] = view.connections.tap(source, tapped))) return true;
                if (result[0] == Connections.Tap.KEEP) return true;
                view.canvas.cancel();
                if (result[0] == Connections.Tap.CLOSE) return true;
                // Reversing an incoming bridge has just replaced both immutable pieces.
                target = view.draft.at(target.x(), target.y());
            } else {
                view.canvas.cancel();
                if (source == target) return true;
            }
        }

        Block b = block(target);
        if (b instanceof Door) {
            Piece door = target;
            if (view.editable && source == null) view.change(() -> DraftBlockControls.toggleDoors(view.draft, door));
            return view.editable || source != null;
        }
        if (b == null || !b.configurable) return source != null;
        if (!view.editable && (b instanceof MessageBlock || b instanceof LogicBlock)) {
            closeInspector();
            try {
                var sourceLayout = view.source != null && view.source.structurallyReadable()
                    ? view.source.schematic().orElseThrow() : NativeLayout.snapshot(view.preview);
                inspector = ReadOnlyConfig.open(view.canvas, b, sourceLayout, target.id(), view.lib.catalog());
            } catch (IOException | RuntimeException e) {
                view.lib.error(e);
            }
        } else if (view.editable && b instanceof SwitchBlock) {
            view.edit(target.withConfig(10, Boolean.FALSE.equals(target.config())));
        } else if (b instanceof MessageBlock || b instanceof LogicBlock || Connections.range(b) > 0 ||
                   view.editable && (b instanceof LightBlock || b instanceof UnitFactory || b instanceof CanvasBlock ||
                       b instanceof TargetDummy || payloadSelector(b) || b instanceof Reconstructor r && r.showAllCommands ||
                       b.configurations.containsKey(Item.class) || b.configurations.containsKey(Liquid.class))) {
            closeInspector();
            view.canvas.link(target);
        } else return source != null;
        return true;
    }

    /** BlockConfigFragment's local table. Never take ownership of the live HUD's selected building. */
    void selected(Piece piece) {
        if (selected == piece) return;
        selected = piece;
        controls.remove();
        controls.clearActions();
        controls.clearChildren();
        if (piece == null) return;
        Block b = block(piece);
        if (b instanceof MessageBlock || b instanceof LogicBlock || b instanceof LightBlock || b instanceof CanvasBlock) {
            controls.button(Icon.pencil, Styles.cleari, () -> pencil(piece)).name("draft-pencil").size(40);
        } else if (b instanceof UnitFactory factory) {
            // Preserve plan indices even when a unit is hidden or banned on the active map.
            var units = factory.plans.map(plan -> plan.unit);
            int plan = piece.config() instanceof Integer current ? current : -1;
            choices(b, units, plan >= 0 && plan < units.size ? units.get(plan) : null,
                unit -> view.edit(piece.withConfig(1, factory.plans.indexOf(p -> p.unit == unit))));
        } else if (b instanceof TargetDummy) {
            DraftBlockControls.dummy(controls, piece, values -> {
                // Keep the input and caret in place while applying each valid field change.
                selected = selected.withConfig(21, values);
                view.edit(selected);
            });
        } else if (b instanceof Reconstructor) {
            var current = piece.config() instanceof ContentRef ref ?
                new ContentBindings(view.draft.state(), NativeLayout::name).name(ref) : null;
            controls.table(Styles.black6, t -> {
                var group = new ButtonGroup<ImageButton>();
                group.setMinCheckCount(0);
                int i = 0;
                for (var command : Vars.content.unitCommands()) {
                    boolean checked = command.name.equals(current) || piece.type() == 23 && piece.config().equals((int)command.id);
                    t.button(command.getIcon(), Styles.clearNoneTogglei, 44, () -> {
                        view.canvas.cancel();
                        setContent(piece, command);
                    }).group(group).checked(checked).name("command-" + command.name).tooltip(command.localized());
                    if (++i % 5 == 0) t.row();
                }
            });
        } else if (payloadSelector(b)) {
            content(piece, DraftBlockControls.payloads(view, b));
        } else if (b.configurations.containsKey(Item.class) || b.configurations.containsKey(Liquid.class)) {
            var options = new Seq<UnlockableContent>();
            if (!b.isModded()) b.getPlanConfigs(options);
            else {
                // Do not call a third-party plan hook while editing a library entry.
                if (b.configurations.containsKey(Item.class)) options.add(Vars.content.items());
                if (b.configurations.containsKey(Liquid.class)) options.add(Vars.content.liquids());
            }
            content(piece, options);
        } else return;
        controls.name = "draft-configuration";
        controls.pack();
        controls.setTransform(true);
        controls.setOrigin(Align.center);
        controls.actions(Actions.scaleTo(0f, 1f), Actions.scaleTo(1f, 1f, .07f, Interp.pow3Out));
        view.addChild(controls);
    }

    void position(Piece source, float ox, float oy, float scale) {
        if (controls.hasParent()) {
            anchor.set(ox + (source.centerX()+.5f)*scale, oy + (source.bottom()-1f/Vars.tilesize)*scale);
            view.canvas.localToAscendantCoordinates(view, anchor);
            controls.setPosition(anchor.x, anchor.y, Align.top);
            controls.keepInStage();
        }
    }

    private void pencil(Piece piece) {
        Block b = block(piece);
        if (!(b instanceof LogicBlock)) view.canvas.cancel();
        try {
            if (b instanceof CanvasBlock canvas) {
                new DraftCanvasDialog(canvas, piece.config(), data -> view.edit(piece.withConfig(14, data))).show();
            } else if (b instanceof LightBlock) {
                Color color = piece.config() instanceof Integer rgba ? new Color(rgba) : Pal.accent.cpy();
                Vars.ui.picker.show(color.a(.5f), false, value -> view.edit(piece.withConfig(1, value.rgba())));
            } else text(piece, b instanceof MessageBlock message ? message : null);
        } catch (IOException | RuntimeException e) {
            view.lib.error(e);
        }
    }

    private static boolean payloadSelector(Block b) {
        return b instanceof Constructor || b instanceof PayloadSource || b instanceof PayloadRouter;
    }

    private void content(Piece piece, Iterable<? extends UnlockableContent> choices) {
        MappableContent selected = piece.config() instanceof ContentRef ref ? Vars.content.getByName(
            ContentType.all[ref.type], new ContentBindings(view.draft.state(), NativeLayout::name).name(ref)) : null;
        choices(block(piece), choices, selected, choice -> setContent(piece, choice));
    }

    private void setContent(Piece piece, MappableContent choice) {
        if (choice == null) view.edit(piece.withConfig(0, null));
        else {
            var bindings = new ContentBindings(view.draft.state(), NativeLayout::name);
            ContentRef ref = bindings.bind(choice.getContentType().ordinal(), choice.name, choice.id);
            view.edit(piece.withConfig(5, ref), bindings.tags());
        }
    }

    // Even with closeSelect=false, ItemSelection.buildTable clears the live HUD's static
    // search field and filters by its planet. Keep search and scroll local to this draft.
    private void choices(Block b, Iterable<? extends UnlockableContent> all, MappableContent selected,
                         Consumer<UnlockableContent> apply) {
        var choices = new ArrayList<UnlockableContent>();
        for (var choice : all) {
            if (!(choice instanceof Block) && choice.isHidden()) continue;
            choices.add(choice);
        }
        Table grid = new Table().top();
        grid.defaults().size(40);
        Consumer<String> populate = query -> {
            grid.clearChildren();
            var group = new ButtonGroup<ImageButton>();
            group.setMinCheckCount(0);
            int i = 0;
            for (var choice : choices) {
                if (!choice.localizedName.toLowerCase().contains(query.toLowerCase())) continue;
                boolean checked = choice == selected;
                grid.button(new TextureRegionDrawable(choice.uiIcon), Styles.clearNoneTogglei,
                    Mathf.clamp(choice.selectionSize, 0, 40), () -> {
                        view.canvas.cancel();
                        apply.accept(checked ? null : choice);
                    }).group(group).checked(checked).tooltip(choice.localizedName);
                if (++i % b.selectionColumns == 0) grid.row();
            }
        };
        populate.accept("");
        Table main = new Table(Styles.black6);
        if (choices.size()/b.selectionColumns > b.selectionRows*1.5f) {
            main.table(s -> {
                s.image(Icon.zoom).padLeft(4);
                s.field("", populate::accept).padBottom(4).left().growX().get().setMessageText("@players.search");
            }).fillX().row();
        }
        ScrollPane pane = new ScrollPane(grid, Styles.smallPane);
        pane.setScrollingDisabled(true, false);
        pane.setOverscroll(false, false);
        pane.setScrollYForce(scroll.getOrDefault(b, 0f));
        pane.update(() -> scroll.put(b, pane.getScrollY()));
        pane.exited(() -> { if (pane.hasScroll()) Core.scene.setScrollFocus(null); });
        main.add(pane).maxHeight(40*b.selectionRows);
        controls.top().add(main);
    }

    private void text(Piece piece, MessageBlock message) throws IOException {
        boolean processor = message == null;
        LogicConfig logic = processor && piece.config() != null ? piece.logic() : null;
        String original = processor ? (logic == null ? "" : logic.code) : (piece.config() instanceof String s ? s : "");
        BaseDialog dialog = new BaseDialog(processor ? block(piece).localizedName : "@editmessage");
        if (!processor) dialog.setFillParent(false);
        TextArea input = processor ? new NumberedArea() : new TextArea("");
        prepare(input, original);
        TextField find = new TextField("");
        find.setMessageText(t("Find", "查找"));
        Table bar = new Table();
        bar.defaults().size(48);
        bar.button(Icon.copy, Styles.cleari, () -> {
            String selection = input.getSelection();
            Core.app.setClipboardText(selection.isEmpty() ? input.getText() : selection);
            view.info(t("Copied", "已复制"));
        }).tooltip("@copy");
        bar.button(Icon.paste, Styles.cleari, () -> {
            String text = Core.app.getClipboardText();
            if (text != null) input.paste(text, true);
            Core.scene.setKeyboardFocus(input);
        }).tooltip("@paste");
        bar.button(t("All", "全选"), Styles.cleart, () -> {
            input.selectAll();
            Core.scene.setKeyboardFocus(input);
        }).width(86);
        if (processor) {
            bar.add(find).width(230).padLeft(10);
            Runnable next = () -> {
                String needle = find.getText();
                if (needle.isEmpty()) return;
                int start = input.getText().indexOf(needle, input.getCursorPosition());
                if (start < 0) start = input.getText().indexOf(needle);
                if (start < 0) view.info(t("No matches", "无匹配"));
                else {
                    input.setSelection(start, start + needle.length());
                    Core.scene.setKeyboardFocus(input);
                }
            };
            bar.button(Icon.right, Styles.cleari, next).tooltip(t("Find next", "查找下一个"));
            find.keyDown(arc.input.KeyCode.enter, next);
        } else {
            bar.label(() -> input.getText().length() + " / " + message.maxTextLength).width(164);
        }
        dialog.cont.add(bar).row();
        if (processor) dialog.cont.add(input).grow().maxWidth(1240).padLeft(72).padRight(16).row();
        else dialog.cont.add(input).size(540, 160).row();
        if (!processor) {
            dialog.cont.pane(p -> p.label(() -> mindustry.core.UI.formatIcons(input.getText())).wrap().width(540).pad(8))
                .height(136).growX().maxWidth(640);
        }
        dialog.buttons.defaults().size(160, 56);
        dialog.buttons.button("@cancel", Icon.left, dialog::hide);
        Runnable apply = () -> {
            String value = input.getText();
            if (value.equals(original)) { dialog.hide(); return; }
            if (!processor && (value.length() > message.maxTextLength ||
                    value.chars().filter(c -> c == '\n').count() > message.maxNewlines)) {
                view.info(t("Message exceeds limits", "信息过长或换行过多") + " · " +
                    message.maxTextLength + " / " + message.maxNewlines);
                return;
            }
            if (view.change(() -> {
                Piece edited = processor ? piece.program(value, logic == null ? List.of() : logic.links)
                    : piece.withConfig(4, value);
                view.draft.edit(edited, view.draft.state().tags());
            })) dialog.hide();
        };
        dialog.buttons.button("@ok", Icon.ok, apply);
        dialog.keyDown(arc.input.KeyCode.s, () -> { if (Core.input.ctrl()) apply.run(); });
        dialog.shown(() -> Core.scene.setKeyboardFocus(input));
        dialog.closeOnBack();
        dialog.show();
    }

    private static void prepare(TextField input, String text) {
        input.setOnlyFontChars(false);
        input.setFocusTraversal(false);
        input.setText(text);
        if (!input.getText().equals(text)) throw new IllegalArgumentException("Cannot display raw text / 无法保留原始文本");
    }

    void tags(Table row) {
        if (view.nativeMetadata) {
            Reflect.invoke(SchematicsDialog.class, Vars.ui.schematics, "buildTags",
                new Object[]{view.preview, row}, Schematic.class, Table.class);
            return;
        }
        var state = view.draft.state();
        var labels = new DraftTags(state.tags());
        labels.build(row, true, view.editable ? () -> {
            var updated = new LinkedHashMap<>(state.tags());
            labels.writeTo(updated);
            view.metadata(updated);
        } : null);
    }

    void metadata() {
        if (view.nativeMetadata) {
            Vars.ui.schematics.showEdit(view.preview);
            Dialogs.top().hidden(() -> {
                view.summary.rebuild();
                view.lib.refresh();
            });
            return;
        }
        var state = view.draft.state();
        var tags = state.tags();
        var labels = new DraftTags(tags);
        BaseDialog dialog = new BaseDialog("@schematic.edit");
        dialog.setFillParent(false);
        dialog.addCloseListener();
        dialog.cont.margin(30);
        dialog.cont.add("@schematic.tags").padRight(6);
        dialog.cont.table(labels::edit).maxWidth(400).fillX().left().row();
        dialog.cont.add("@name").padRight(6);
        TextField name = dialog.cont.field("", null).name("draft-name").size(400, 55).left().get();
        dialog.cont.row();
        dialog.cont.add("@editor.description").padRight(6);
        TextArea description = dialog.cont.area("", Styles.areaField, ignored -> {})
            .name("draft-description").size(400, 140).left().get();
        prepare(name, view.name());
        prepare(description, tags.getOrDefault("description", ""));
        Runnable accept = () -> {
            var updated = new LinkedHashMap<>(tags);
            if (!name.getText().equals(view.name())) updated.put("name", name.getText());
            if (!description.getText().equals(tags.getOrDefault("description", ""))) updated.put("description", description.getText());
            labels.writeTo(updated);
            if (view.metadata(updated)) dialog.hide();
        };
        dialog.buttons.defaults().size(210, 64).pad(4);
        dialog.buttons.button("@ok", Icon.ok, accept).name("draft-accept").disabled(b -> name.getText().isEmpty());
        dialog.buttons.button("@cancel", Icon.cancel, dialog::hide).name("draft-cancel");
        dialog.keyDown(KeyCode.enter, () -> {
            if (!name.getText().isEmpty() && !description.hasKeyboard()) accept.run();
        });
        dialog.show();
    }

    /** Render source lines in the gutter, without inserting characters or numbering soft wraps. */
    private static final class NumberedArea extends TextArea {
        private String indexed;
        private int[] numbers;

        NumberedArea() {
            super("");
            addListener(new InputListener() {
                @Override public boolean scrolled(InputEvent e, float x, float y, float ax, float ay) {
                    int last = Math.max(0, getLines() - Math.max(1, linesShowing));
                    firstLineShowing = Math.clamp(firstLineShowing + Math.round(ay * 3), 0, last);
                    return true;
                }
            });
            update(() -> {
                if (Core.scene.hit(Core.input.mouseX(), Core.input.mouseY(), true) == this) Core.scene.setScrollFocus(this);
            });
        }

        @Override protected void drawText(Font font, float x, float y) {
            super.drawText(font, x, y);
            String text = getText();
            if (indexed != text) {
                indexed = text;
                numbers = new int[text.length()+1];
                numbers[0] = 1;
                for (int i = 0; i < text.length(); i++) numbers[i+1] = numbers[i] + (text.charAt(i) == '\n' ? 1 : 0);
            }
            var previous = font.getColor().toFloatBits();
            font.setColor(Pal.accent);
            int end = Math.min(linesBreak.size / 2, firstLineShowing + linesShowing);
            for (int i = firstLineShowing; i < end; i++) {
                int pos = linesBreak.get(2*i);
                if (pos > 0 && text.charAt(pos-1) != '\n') continue;
                font.draw(String.valueOf(numbers[pos]), x - Scl.scl(22), y - (i-firstLineShowing)*font.getLineHeight(), Align.right);
            }
            font.getColor().abgr8888(previous);
        }
    }
}
