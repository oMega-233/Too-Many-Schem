package io.github.schematiclibrary.mod;

import arc.scene.ui.Label;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DialogsTest {
    @Test void onlyShowMissingInformationWhenHoveringAHeader() {
        var label = new Label("Sets/demo.msch", null) {
            @Override public float getPrefWidth() { return 120f; }
        };
        label.setWidth(120);
        assertFalse(Dialogs.clipped(label, "Sets/demo.msch"));
        label.setWidth(119);
        assertTrue(Dialogs.clipped(label, label.getText()));
        label.setWidth(240);
        assertFalse(Dialogs.clipped(label, label.getText()));
        label.setText("D:/…/Workshop");
        assertTrue(Dialogs.clipped(label, "D:/Downloads/Workshop"));
        assertFalse(Dialogs.clipped(label, ""));
    }
}
