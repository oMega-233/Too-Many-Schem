package io.github.schematiclibrary.mod.manage;

import arc.scene.ui.layout.Table;
import io.github.schematiclibrary.compare.Transform;
import io.github.schematiclibrary.mod.Library;
import io.github.schematiclibrary.mod.manage.ReviewSession.Report;
import io.github.schematiclibrary.mod.manage.ReviewSession.Side;
import mindustry.ui.Styles;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** Use the selected members' aligned centers, as in the two review canvases. */
final class DifferenceSummary {
    static List<String> additions(Side larger, Side smaller) {
        var taken = ReviewCanvas.centers(smaller);
        var tiles = larger.file().schematic().orElseThrow().tiles;
        var result = new ArrayList<String>();
        var centers = ReviewCanvas.centers(larger);
        centers.entrySet().stream().filter(entry -> !taken.containsKey(entry.getKey()))
            .sorted(Comparator.comparingInt(entry -> entry.getValue())).forEach(entry -> {
                var tile = tiles.get(entry.getValue());
                Transform.Point point = entry.getKey();
                result.add(tile.block + " @ (" + tile.x + ", " + tile.y + ") → (" +
                    half(point.x()) + ", " + half(point.y()) + ")");
            });
        return result;
    }

    private static String half(int n) {
        return n % 2 == 0 ? Integer.toString(n/2) : Double.toString(n/2d);
    }

    static void show(Table footer, Library lib, Side left, Side right, MergeReview merge, Report report) {
        if (right == null) return;
        int delta = right.prepared().size() - left.prepared().size();
        String text = lib.t("Exact match under these rules", "按当前规则完全匹配");
        if (delta != 0) {
            var lines = delta > 0 ? additions(right, left) : additions(left, right);
            text = (delta > 0 ? lib.t("Right", "右侧") : lib.t("Left", "左侧")) + " +" + lines.size()
                + "   " + String.join("\n", lines);
        }
        if (merge != null) {
            text += "\n" + lib.t("Keeping the incoming file replaces ", "保留传入图将替换 ")
                + merge.replacementsFor(right.file()).stream()
                    .map(report::relativePath)
                    .collect(Collectors.joining(", "));
        }
        String description = text;
        footer.pane(Styles.smallPane, body -> body.add(description).name("review-differences").left().wrap().growX())
            .scrollX(false).growX().maxHeight(68f).pad(4f);
    }
}
