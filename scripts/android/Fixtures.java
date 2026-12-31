package tms.test;

import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static io.github.mindustrysim.MschSchematic.*;

/** Small, deterministic test library. No user files are needed. */
public class Fixtures {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createDirectories(Path.of("fixtures"));
        String[] names={"Press","Kiln","Smelter","Mixer","Plastanium","Blast","Surge","Phase","Battery","Steam","Silicon","Melter"};
        String[] machines={"graphite-press","kiln","silicon-smelter","pyratite-mixer","plastanium-compressor","blast-mixer",
            "surge-smelter","phase-weaver","battery-large","steam-generator","silicon-smelter","melter"};
        for(int i=0;i<names.length;i++){
            int size=(i==4 || i==6 || i==8) ? 3 : 2;
            int width=(i==0 ? 5 : 2+i%3)*size+2;
            var tiles=new ArrayList<Tile>();
            for(int y:new int[]{0,size+1,2*size+2}) for(int x=0;x<width;x++)
                tiles.add(tile(i%2==0 ? "titanium-conveyor" : "plastanium-conveyor",x,y,null,0,y==0?0:2));
            for(int x=1;x<width-1;x+=size) for(int y:new int[]{1,size+2})
                tiles.add(tile(machines[i],x+(size-1)/2,y+(size-1)/2,null,0,0));
            if(i%3!=1) for(int x:new int[]{0,width-1}) {
                tiles.add(tile("bridge-conveyor",x,1,point(0,size+1),7,0));
                tiles.add(tile("bridge-conveyor",x,size+2,null,0,0));
            }
            if (i == 11) {
                tiles.add(tile("core-shard", width + 1, 1, null, 0, 0));
                width += 3;
            }
            String label=i==8||i==9 ? "Power" : i%3==1 ? "Compact" : "Factory";
            byte[] raw=write(create(width,2*size+3,Map.of("name",names[i],"labels","[\""+label+"\"]"),tiles));
            Files.write(dir.resolve(i+".msch"),raw);
        }
        byte[] press=Files.readAllBytes(dir.resolve("0.msch"));
        Files.write(dir.resolve("clone.msch"),press);
        try(var zip=new ZipOutputStream(Files.newOutputStream(Path.of("incoming.zip")))){
            zip.putNextEntry(new ZipEntry("incoming/press.msch"));
            zip.write(press);
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("incoming/router.msch"));
            zip.write(write(create(1,1,Map.of("name","New router"), List.of(tile("router",0,0,null,0,0)))));
            zip.closeEntry();
        }
    }
}
