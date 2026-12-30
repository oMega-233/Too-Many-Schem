package io.github.schematiclibrary.mod.browse;

import arc.scene.style.Drawable;
import io.github.schematiclibrary.mod.Library;
import mindustry.gen.Icon;

enum BatchAction {
    TAGS("Edit tags", "修改标签"), ROTATE("Rotate core schematics", "旋转核心蓝图"),
    RENAME("Rename files", "按蓝图名重命名文件"), ERASE("Erase blocks", "擦除方块");

    private final String en, zh;
    BatchAction(String en, String zh) { this.en = en; this.zh = zh; }
    String title(Library lib) { return lib.t(en, zh); }
    String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    Drawable icon() {
        return switch (this) {
            case TAGS -> Icon.tags;
            case ROTATE -> Icon.rotate;
            case RENAME -> Icon.pencil;
            case ERASE -> Icon.eraser;
        };
    }
}
