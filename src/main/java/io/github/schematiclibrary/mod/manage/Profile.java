package io.github.schematiclibrary.mod.manage;

import arc.Core;
import arc.scene.ui.CheckBox;
import arc.scene.ui.Slider;
import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.compare.Rules;
import io.github.schematiclibrary.compare.Rules.InformationMode;
import io.github.schematiclibrary.mod.Library;
import mindustry.ui.Styles;
import mindustry.graphics.Pal;

import java.util.function.Consumer;

/** Persist rule names separately from the search limit so changing N reuses projections. */
record Profile(Rules rules, int allowance) {
    private static final String PREFIX = "schematic-library.compare.";

    static Profile load() {
        var defaults = Rules.defaults();
        var previous = mode("information", defaults.messages());
        return new Profile(new Rules(
            value("power", defaults.ignorePowerStorage()),
            value("logistics", defaults.ignoreLogistics()),
            value("unloaders", defaults.ignoreUnloaders()),
            value("fluids", defaults.ignoreFluids()),
            value("pumps", defaults.ignorePumps()),
            value("storage", defaults.ignoreStorage()),
            mode("messages", previous),
            mode("processors", previous),
            value("orientation", defaults.ignoreOrientation()),
            value("metadata", defaults.ignoreMetadata()),
            value("bridge", defaults.ignoreBridgeState())
        ), Core.settings.getInt(PREFIX + "additional", 0));
    }

    private static InformationMode mode(String key, InformationMode fallback) {
        // Older profiles stored the original enum positions, first shared and then per row.
        return switch (String.valueOf(Core.settings.get(PREFIX + key, null))) {
            case "0", "KEEP" -> InformationMode.KEEP;
            case "1", "IGNORE_CONTENT" -> InformationMode.IGNORE_CONTENT;
            case "2", "IGNORE_ALL" -> InformationMode.IGNORE_ALL;
            default -> fallback;
        };
    }

    private static boolean value(String key, boolean fallback) {
        return Core.settings.getBool(PREFIX + key, fallback);
    }

    void save() {
        Core.settings.put(PREFIX + "power", rules.ignorePowerStorage());
        Core.settings.put(PREFIX + "logistics", rules.ignoreLogistics());
        Core.settings.put(PREFIX + "unloaders", rules.ignoreUnloaders());
        Core.settings.put(PREFIX + "fluids", rules.ignoreFluids());
        Core.settings.put(PREFIX + "pumps", rules.ignorePumps());
        Core.settings.put(PREFIX + "storage", rules.ignoreStorage());
        Core.settings.put(PREFIX + "messages", rules.messages().name());
        Core.settings.put(PREFIX + "processors", rules.processors().name());
        Core.settings.put(PREFIX + "orientation", rules.ignoreOrientation());
        Core.settings.put(PREFIX + "metadata", rules.ignoreMetadata());
        Core.settings.put(PREFIX + "bridge", rules.ignoreBridgeState());
        Core.settings.put(PREFIX + "additional", allowance);
    }

    /** The desktop sidebar separates projection rules from the maximum difference. */
    void controls(Table rulesBox, Table limit, Library lib, Consumer<Profile> apply) {
        rulesBox.add(lib.t("Rules · checked = ignored", "查重规则 · 勾选即忽略")).color(Pal.accent)
            .colspan(2).left().height(26).padBottom(3).row();
        var power = check(rulesBox, lib.t("Power", "输电与储电"), rules.ignorePowerStorage(),
            lib.t("Power transmission and storage, excluding generators", "忽略输电和储电，保留发电机"));
        var logistics = check(rulesBox, lib.t("Logistics", "物流"), rules.ignoreLogistics(),
            lib.t("Logistics on layouts with processing factories", "仅忽略含加工厂蓝图中的物流方块"));
        rulesBox.row();
        var unloaders = check(rulesBox, lib.t("Unloaders", "装卸器"), rules.ignoreUnloaders(), null);
        var fluids = check(rulesBox, lib.t("Fluids", "流体运输"), rules.ignoreFluids(), null);
        rulesBox.row();
        var pumps = check(rulesBox, lib.t("Pumps", "泵与抽水机"), rules.ignorePumps(),
            lib.t("Pumps and extractors", null));
        var storage = check(rulesBox, lib.t("Storage", "仓储与核心"), rules.ignoreStorage(),
            lib.t("Storage and cores", null));
        rulesBox.row();
        var orientation = check(rulesBox, lib.t("Facing", "朝向"), rules.ignoreOrientation(),
            lib.t("Facing of rotatable blocks", "可旋转方块的朝向"));
        var metadata = check(rulesBox, lib.t("Metadata", "元数据"), rules.ignoreMetadata(),
            lib.t("Ignore names, descriptions and tags", "忽略名称、描述和标签"));
        rulesBox.row();
        var bridge = rulesBox.check(lib.t("Bridge connection state", "桥连接状态"),
            rules.ignoreBridgeState(), value -> {}).colspan(2).minHeight(0).left().grow()
            .tooltip(lib.t("Whether a bridge has a valid target", "桥是否有有效连接")).get();
        bridge.left();
        bridge.getImageCell().size(26).padRight(6);
        rulesBox.row();
        var choices = rulesBox.table().colspan(2).growX().padTop(5).padBottom(3).get();

        var extra = new Slider(0, 20, 1, false);
        extra.setValue(allowance);
        limit.label(() -> lib.t("Max extra", "额外方块上限") + "  [accent]" + (int)extra.getValue())
            .left().height(34).padRight(8);
        limit.add(extra).name("review-limit").height(30).growX().tooltip(lib.t(
            "Extra buildings on one side, 0 for exact groups only", "允许单侧额外方块数，0 表示仅完全匹配"));

        var messages = new ModeSelector(rules.messages());
        var processors = new ModeSelector(rules.processors());
        Runnable changed = () -> apply.accept(new Profile(new Rules(power.isChecked(), logistics.isChecked(),
            unloaders.isChecked(), fluids.isChecked(), pumps.isChecked(), storage.isChecked(),
            messages.selected, processors.selected,
            orientation.isChecked(), metadata.isChecked(), bridge.isChecked()), (int)extra.getValue()));
        messages.add(choices, lib, "messages", lib.t("Messages", "信息板"), changed);
        processors.add(choices, lib, "processors", lib.t("Processors", "处理器"), changed);
        for (var button : new CheckBox[]{power, logistics, unloaders, fluids, pumps, storage, orientation, metadata, bridge}) {
            button.changed(changed);
        }
        // Arc emits a final change on release, even if the pointer stopped between steps.
        extra.changed(() -> { if (!extra.isDragging()) changed.run(); });
    }

    private static final class ModeSelector {
        InformationMode selected;

        ModeSelector(InformationMode initial) { selected = initial; }

        void add(Table table, Library lib, String key, String title, Runnable changed) {
            table.add(title).left().color(Pal.accent).padRight(4);
            choice(table, key, InformationMode.IGNORE_ALL, changed,
                lib.t("Skip", "全部忽略"), lib.t("Exclude these blocks", "不比较这类方块"));
            choice(table, key, InformationMode.IGNORE_CONTENT, changed,
                lib.t("Blocks", "保留方块"),
                lib.t("Keep the blocks but ignore text, code and links", "保留方块，忽略文字、代码与连接"));
            choice(table, key, InformationMode.KEEP, changed,
                lib.t("Full", "全保留"), lib.t("Compare blocks and all their contents", "比较方块和全部内容"));
            table.row();
        }

        private void choice(Table table, String key, InformationMode mode, Runnable changed, String label, String tip) {
            table.button(label, Styles.flatTogglet, () -> {
                selected = mode;
                changed.run();
            }).name("review-" + key + "-" + mode).checked(b -> selected == mode)
                .height(33).growX().pad(1).tooltip(tip).get().margin(2);
        }
    }

    private static CheckBox check(Table table, String text, boolean initial, String tip) {
        var button = new CheckBox(text);
        button.left();
        button.getImageCell().size(26).padRight(6);
        var cell = table.add(button).minHeight(0).left().grow().uniformX().checked(initial);
        if (tip != null) cell.tooltip(tip);
        return button;
    }
}
