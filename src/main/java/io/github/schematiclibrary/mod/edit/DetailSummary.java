package io.github.schematiclibrary.mod.edit;

import arc.Core;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.scene.event.Touchable;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import arc.util.Align;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;

/** The stock schematic information above and below the moving SchematicImage. */
final class DetailSummary {
    private final Details view;
    private final Table heading = new Table(), body = new Table();
    private final ScrollPane requirements = new ScrollPane(body, Styles.smallPane);
    private float rowWidth, available, maxHeight;
    private boolean folded;

    DetailSummary(Details view) {
        this.view = view;
        heading.touchable = Touchable.childrenOnly;
        requirements.setScrollingDisabled(true, false);
        view.canvas.addChild(heading);
        view.canvas.addChild(requirements);
        rebuild();
    }

    void toggle() {
        folded = !folded;
        view.canvas.fit();
    }

    void rebuild() {
        String kind = view.temporary() ? view.t("Clipboard", "剪贴板") : Core.bundle.get("schematic");
        view.title.setText("[[" + kind + "] " + view.name()
            + (view.draft.dirty() ? view.t("  · Modified", "  · 已修改") : ""));
        heading.clearChildren();
        body.clearChildren();
        var preview = view.preview;
        var bounds = view.draft.bounds();
        int w = preview == null ? bounds.width() : preview.width;
        int h = preview == null ? bounds.height() : preview.height;
        if (!view.problem.isBlank()) heading.add(view.problem, Color.orange).wrap().growX().row();
        heading.add(Core.bundle.format("schematic.info", w, h, view.draft.state().pieces().size()))
            .color(Color.lightGray).row();
        heading.table(view.config::tags).fillX().pad(6).row();
        if (preview != null) {
            var items = body.table(row -> {
                int n = 0;
                for (var stack : preview.requirements()) {
                    row.image(stack.item.uiIcon).left().size(Vars.iconMed);
                    row.label(() -> {
                        var core = Vars.player.core();
                        if (Vars.state.isMenu() || core == null || Vars.state.rules.infiniteResources
                            || core.items.has(stack.item, stack.amount)) return "[lightgray]" + stack.amount;
                        return "[scarlet]" + core.items.get(stack.item) + "[lightgray]/" + stack.amount;
                    }).padLeft(2).left().padRight(4);
                    if (++n % 4 == 0) row.row();
                }
            }).pad(6).get();
            body.row();
            rowWidth = items.getPrefWidth() + Scl.scl(12);
            float prod = preview.powerProduction() * 60, use = preview.powerConsumption() * 60;
            if (!Mathf.zero(prod) || !Mathf.zero(use)) {
                body.table(row -> {
                    if (!Mathf.zero(prod)) {
                        row.image(Icon.powerSmall).color(Pal.powerLight).padRight(3);
                        row.add("+" + Strings.autoFixed(prod, 2), Pal.powerLight);
                        if (!Mathf.zero(use)) row.add().width(15);
                    }
                    if (!Mathf.zero(use)) {
                        row.image(Icon.powerSmall).color(Pal.remove).padRight(3);
                        row.add("-" + Strings.autoFixed(use, 2), Pal.remove);
                    }
                }).row();
            }
        } else rowWidth = 0;
        String description = view.nativeMetadata ? preview.description() : view.draft.state().tags().getOrDefault("description", "");
        if (!description.isEmpty()) {
            var text = body.add("[lightgray]" + description);
            rowWidth = Math.max(rowWidth, text.get().getPrefWidth() + Scl.scl(16));
            text.wrap().padTop(20).growX().maxWidth(500).padLeft(8).padRight(8).row();
        }
        requirements.invalidateHierarchy();
        if (available > 0) measure(available, maxHeight);
    }

    float minWidth() {
        return folded ? 0 : Math.min(heading.getWidth(), Math.max(heading.getPrefWidth(), rowWidth));
    }
    float above() { return folded ? 0 : heading.getHeight(); }
    float below() { return folded ? 0 : requirements.getHeight(); }

    void measure(float clearWidth, float height) {
        available = clearWidth;
        maxHeight = height;
        float width = Math.min(available, Scl.scl(516));
        heading.setWidth(width);
        heading.setHeight(heading.getPrefHeight());
        body.setWidth(width);
        body.validate();
        requirements.setSize(width, Math.min(body.getPrefHeight(), height * .33f));
        requirements.touchable = body.getPrefHeight() > requirements.getHeight()
            ? Touchable.enabled : Touchable.disabled;
    }

    void place(float center, float top, float bottom, boolean editing) {
        heading.visible = requirements.visible = !folded && view.hud.visible && !editing;
        heading.setPosition(center, top, Align.bottom);
        requirements.setPosition(center, bottom, Align.top);
    }
}
