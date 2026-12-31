package tms.test;

import arc.Core;
import arc.Events;
import arc.files.Fi;
import arc.math.geom.Vec2;
import arc.scene.Element;
import arc.scene.Group;
import arc.scene.ui.*;
import arc.input.InputProcessor;
import arc.input.KeyCode;
import arc.scene.ui.layout.Scl;
import arc.util.Reflect;
import io.github.schematiclibrary.mod.Dialogs;
import mindustry.Vars;
import mindustry.game.EventType.*;
import mindustry.mod.Mod;

import java.util.List;

/** Test-only companion. Observe the rendered Arc scene without dispatching any events. */
public final class SceneProbe extends Mod {
    private long next, release, openNanos;
    private boolean opening;
    private final StringBuilder rows = new StringBuilder();

    public SceneProbe() {
        Events.on(ClientLoadEvent.class, e -> {
            Core.input.getInputProcessors().insert(0, new InputProcessor() {
                // The Android host desugars InputProcessor defaults into its own companion.
                @Override public boolean keyDown(KeyCode key) { return false; }
                @Override public boolean keyUp(KeyCode key) { return false; }
                @Override public boolean keyTyped(char key) { return false; }
                @Override public boolean touchDown(int x, int y, int id, KeyCode key) { return false; }
                @Override public boolean touchDragged(int x, int y, int id) { return false; }
                @Override public boolean mouseMoved(int x, int y) { return false; }
                @Override public boolean scrolled(float x, float y) { return false; }
                @Override public boolean touchUp(int x, int y, int id, KeyCode key) {
                    release = System.nanoTime();
                    return false;
                }
            });
            Events.run(Trigger.uiDrawEnd, () -> {
                if (Dialogs.top() != Vars.ui.schematics) opening = true;
                else if (opening && Vars.ui.schematics.find("schematic-card-0") != null) {
                    opening = false;
                    openNanos = System.nanoTime() - release;
                }
            });
            Fi request = Vars.dataDirectory.child("scene.request");
            Fi output = Vars.dataDirectory.child("scene.tsv");
            Events.run(Trigger.update, () -> {
                long now = System.nanoTime();
                if (now < next) return;
                next = now + 80000000L;
                if (!request.exists()) return;
                try {
                    rows.setLength(0);
                    var dialog = Dialogs.top();
                    rows.append(dialog == null ? "Menu" : dialog.getClass().getSimpleName())
                        .append('\t').append(Core.graphics.getWidth()).append('\t').append(Core.graphics.getHeight())
                        .append('\t').append(Scl.scl()).append('\n');
                    rows.append("Clock\topen-ns\t0\t0\t0\t0\t-\t-\t").append(openNanos).append('\n');
                    if (dialog == null) {
                        for (Element child : Core.scene.getElements()) visit(child);
                    } else visit(dialog);
                    output.writeString(rows.toString());
                } catch (RuntimeException ex) {
                    output.writeString("ERROR " + ex);
                } finally {
                    request.delete();
                }
            });
        });
    }

    private void visit(Element node) {
        if (!node.visible) return;
        String kind = node.getClass().getSimpleName();
        String name = node.name == null ? "" : node.name;
        String text = "";
        if (node instanceof Label label) text = label.getText().toString();
        if (node instanceof TextField input) text = input.getText();
        if (node instanceof TextButton button) text = button.getText().toString();
        if (kind.equals("DetailCanvas")) {
            Object view = Reflect.get(node, "view");
            Object draft = Reflect.get(view, "draft");
            Object state = Reflect.get(draft, "current");
            List<?> tiles = Reflect.get(state, "pieces");
            text = tiles.size() + " " + Reflect.<Boolean>invoke(node, "pending") + " " + Reflect.<Float>get(node, "scale")
                + " " + Reflect.<Float>get(node, "ox") + " " + Reflect.<Float>get(node, "oy");
        }
        if (kind.equals("ReviewCanvas")) {
            Object camera = Reflect.get(node, "camera");
            text = Reflect.<Float>get(camera, "zoom") + " " + Reflect.<Float>get(camera, "panX");
        }
        if (!name.isEmpty() || !text.isEmpty() || node instanceof Button || node instanceof TextField) {
            Vec2 a = node.localToStageCoordinates(new Vec2());
            Vec2 b = node.localToStageCoordinates(new Vec2(node.getWidth(), node.getHeight()));
            int x = Math.round((a.x + b.x)/2), y = Math.round((a.y + b.y)/2);
            if (x >= 0 && x < Core.graphics.getWidth() && y >= 0 && y < Core.graphics.getHeight()) {
                Element hit = Core.scene.hit(x, y, true);
                rows.append(kind).append('\t').append(clean(name)).append('\t')
                    .append(x).append('\t').append(Core.graphics.getHeight()-y).append('\t')
                    .append(Math.round(b.x-a.x)).append('\t').append(Math.round(b.y-a.y)).append('\t')
                    .append(hit != null && hit.isDescendantOf(node) ? "hit" : "-").append('\t')
                    .append(node instanceof Button btn ? (btn.isDisabled() ? "disabled" : btn.isChecked() ? "on" : "off") : "-")
                    .append('\t').append(clean(text)).append('\n');
            }
        }
        if (node instanceof Group group) for (Element child : group.getChildren()) visit(child);
    }

    private static String clean(String s) {
        return s.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
    }
}
