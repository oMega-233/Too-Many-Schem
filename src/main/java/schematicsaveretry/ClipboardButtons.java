package schematicsaveretry;

import arc.Core;
import arc.scene.Group;
import arc.scene.ui.Image;
import arc.scene.ui.ImageButton;
import arc.scene.ui.TextButton;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import mindustry.Vars;
import mindustry.game.Schematic;
import mindustry.game.Schematics;
import mindustry.gen.Icon;
import mindustry.input.InputHandler;

/** The placement palette and the selection controls are rebuilt independently. */
final class ClipboardButtons{
    private ImageButton paste;
    private Group selection;

    void update(){
        if(Vars.state.isMenu()) return;
        if(paste == null || paste.getScene() == null){
            Table bar = Vars.ui.hudGroup.find("inputTable");
            if(bar != null){
                ImageButton library = bar.find(e -> e instanceof ImageButton);
                paste = bar.button(Icon.download, library.getStyle(), ClipboardButtons::paste)
                    .name("schematic-clipboard-paste").tooltip("@load.clipboard").get();
                // Fit five actions in the original four slots, including in campaign.
                for(Cell cell : bar.getCells()){
                    if(cell.get() instanceof ImageButton) cell.width(48f * 4 / 5);
                    if(cell.get() instanceof Image) cell.colspan(5);
                }
            }
        }

        Group group = Vars.control.input.uiGroup;
        if(group == selection) return;
        selection = group;
        if(group == null) return;
        TextButton save = group.find(e -> e instanceof TextButton &&
            ((TextButton)e).getText().toString().equals(Core.bundle.get("schematic.add")));
        if(save == null) return;
        Table row = (Table)save.parent;
        row.getCell(save).width(196f);
        row.button(Icon.copy, ClipboardButtons::copy).size(50f).padLeft(4f)
            .name("schematic-clipboard-copy").tooltip("@copy.clipboard");
    }

    private static void paste(){
        if(!Vars.state.rules.schematicsAllowed){
            Vars.ui.showInfo("@schematic.disabled");
            return;
        }

        Schematic schematic;
        try{
            String text = Core.app.getClipboardText();
            schematic = Schematics.readBase64(text == null ? "" : text);
        }catch(RuntimeException invalid){
            Vars.ui.showInfoFade("@rules.invaliddata");
            return;
        }

        schematic.tags.remove("steamid");
        InputHandler input = Vars.control.input;
        input.useSchematic(schematic);
        input.lastSchematic = input.selectPlans.isEmpty() ? null : schematic;
    }

    private static void copy(){
        Schematic selection = Vars.control.input.lastSchematic;
        if(selection == null) return;
        try{
            Core.app.setClipboardText(Vars.schematics.writeBase64(selection));
            Vars.ui.showInfoFade("@copied");
        }catch(RuntimeException error){
            Vars.ui.showException(error);
        }
    }
}
