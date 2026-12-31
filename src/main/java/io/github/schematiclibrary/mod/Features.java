package io.github.schematiclibrary.mod;

import arc.Core;
import arc.scene.ui.Slider;
import arc.scene.ui.layout.Scl;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.ui.Elems;

import java.util.EnumSet;

/** Feature switches apply at launch. The count opacity slider applies immediately. */
final class Features {
    private static final String opacityKey = "schematic-library-count-opacity";
    private static final String panelKey = "schematic-library-panel-opacity";
    static float panelAlpha() { return Core.settings.getInt(panelKey, defaultOpacity) / 100f; }

    private static final int defaultOpacity = 80;
    private int countOpacity = Core.settings.getInt(opacityKey, defaultOpacity);

    float badgeAlpha() { return countOpacity / 100f; }

    enum Feature {
        RETRY("Retry the name after declining overwrite", "取消覆盖后返回蓝图命名"),
        CLIPBOARD("HUD clipboard actions", "游戏内剪贴板按钮"),
        BROWSER("Enhanced schematic browser", "增强蓝图库"),
        FILTERS("Block filter", "方块筛选", BROWSER),
        DISPLAYS("Logic display preview", "逻辑绘图预览", BROWSER),
        EDITOR("Edit in details", "在详情中编辑蓝图", BROWSER),
        HISTORY("Archive and operation history", "可撤销归档与操作历史");

        final String en, zh, key;
        final Feature parent;

        Feature(String en, String zh) { this(en, zh, null); }

        Feature(String en, String zh, Feature parent) {
            this.en = en;
            this.zh = zh;
            this.parent = parent;
            key = "schematic-library-" + name().toLowerCase(java.util.Locale.ROOT);
        }

        boolean selected() { return Core.settings.getBool(key, true); }
    }

    private final EnumSet<Feature> active = EnumSet.noneOf(Feature.class);

    Features() {
        for (Feature feature : Feature.values()) if (feature.selected()) active.add(feature);
    }

    boolean enabled(Feature feature) {
        return active.contains(feature) && (feature.parent == null || active.contains(feature.parent));
    }

    static String text(String en, String zh) {
        return "zh".equals(Core.bundle.getLocale().getLanguage()) ? zh : en;
    }

    void installSettings(boolean standalone) {
        Vars.ui.settings.addCategory(text("Too Many Schem", "蓝图库增强"), Icon.book,
            table -> populate(table, standalone));
    }

    private boolean pending() {
        for (Feature feature : Feature.values()) if (feature.selected() != active.contains(feature)) return true;
        return false;
    }

    private void populate(Table table, boolean standalone) {
        table.defaults().left().pad(6);
        if (standalone) table.add(text("[accent]Schematic Clipboard & Save Retry handles the first two actions.",
            "[accent]前两项由已启用的独立重试 MOD 提供。")).row();
        float width = Math.min(500f, Core.graphics.getWidth() / 1.2f / Scl.scl(1f));
        var opacity = new Slider(0, 100, 5, false);
        opacity.setValue(countOpacity);
        opacity.moved(value -> {
            countOpacity = (int)value;
            Core.settings.put(opacityKey, countOpacity);
        });
        var background = new Slider(0, 100, 5, false);
        background.setValue(Core.settings.getInt(panelKey, defaultOpacity));
        background.moved(value -> Core.settings.put(panelKey, (int)value));
        for (Feature feature : Feature.values()) {
            var box = Elems.check(text(feature.en, feature.zh), feature::selected,
                value -> Core.settings.put(feature.key, value));
            if (standalone && (feature == Feature.RETRY || feature == Feature.CLIPBOARD)) box.setDisabled(true);
            if (feature.parent != null) box.setDisabled(() -> !feature.parent.selected());
            float indent = feature.parent == null ? 0f : 32f;
            table.add(box).minWidth(width - indent).fillX().height(45f).padLeft(6f + indent).row();
            if (feature == Feature.FILTERS) {
                table.table(row -> {
                    row.add(text("Count badge opacity", "数量角标不透明度")).padRight(12);
                    row.add(opacity).name("count-opacity").growX().minWidth(100);
                    row.label(() -> countOpacity + "%").padLeft(10).width(64);
                }).padLeft(6f + indent).growX().row();
                if (Vars.mobile) table.table(row -> {
                    row.add(text("Filter opacity", "筛选面板不透明度")).padRight(12);
                    row.add(background).name("panel-opacity").growX().minWidth(100);
                    row.label(() -> (int)background.getValue() + "%").padLeft(10).width(64);
                }).padLeft(6f + indent).growX().row();
            }
        }
        table.label(() -> pending() ? text("[accent]Restart Mindustry to apply changes.", "[accent]重启游戏后应用更改。") : "").row();
        table.table(actions -> {
            actions.defaults().width(210f).height(54f).pad(3f);
            actions.button(text("Enable all", "全部启用"), () -> {
                for (Feature f : Feature.values()) Core.settings.put(f.key, true);
            });
            actions.button("@settings.reset", () -> {
                for (Feature f : Feature.values()) Core.settings.remove(f.key);
                Core.settings.remove(Library.ARCHIVE_METHOD);
                opacity.setValue(defaultOpacity);
                Core.settings.remove(opacityKey);
                background.setValue(defaultOpacity);
                Core.settings.remove(panelKey);
            });
        });
    }
}
