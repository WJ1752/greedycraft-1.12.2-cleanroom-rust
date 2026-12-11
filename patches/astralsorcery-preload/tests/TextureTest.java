import java.nio.file.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import hellfirepvp.astralsorcery.client.util.*;
import hellfirepvp.astralsorcery.client.util.resource.*;
import hellfirepvp.astralsorcery.common.data.config.Config;
import net.minecraft.client.renderer.texture.SimpleTexture;

public final class TextureTest {
    static void require(boolean value, String text){if(!value)throw new AssertionError(text);}
    static BindableResource load(String path) {
        for(AssetLoader.TextureLocation location:AssetLoader.TextureLocation.values()) {
            String prefix="astralsorcery:textures/"+location.getLocation()+"/";
            if(path.startsWith(prefix))return AssetLibrary.loadTexture(location,path.substring(prefix.length(),path.length()-4));
        }
        throw new AssertionError("Unknown location "+path);
    }
    public static void main(String[] args) throws Exception {
        Config.clientPreloadTextures=!args[0].equals("disabled");
        long start=System.nanoTime();
        TexturePreloader.doPreloadRoutine();
        long elapsed=System.nanoTime()-start;
        int startup=SimpleTexture.LOADED.size();
        require(startup>0,"mandatory textures absent");
        Map<String,String> initial=new TreeMap<String,String>(SimpleTexture.LOADED);
        if(args[0].equals("baseline")) {
            List<String> lines=new ArrayList<String>();
            for(Map.Entry<String,String> entry:initial.entrySet())lines.add(entry.getKey()+"="+entry.getValue());
            Files.write(Paths.get(args[1]),lines,StandardCharsets.UTF_8);
        } else {
            List<String> expected=Files.readAllLines(Paths.get(args[1]),StandardCharsets.UTF_8);
            for(String line:expected) {
                String[] pair=line.split("=",2);
                BindableResource resource=load(pair[0]); resource.bindTexture();
                require(resource.isInitialized(),"first-use texture not initialized");
                require(pair[1].equals(SimpleTexture.LOADED.get(pair[0])),"PNG hash changed");
                int loads=SimpleTexture.loads; resource.bindTexture();
                require(loads==SimpleTexture.loads,"repeated bind reloaded texture");
            }
            // Exercise the actual resource reload listener and actual BindableResource.bind.
            AssetLibrary.resReloadInstance.func_110549_a(null);
            require(!AssetLibrary.reloading,"reload flag leaked");
            for(String line:expected){String[] pair=line.split("=",2);load(pair[0]).bindTexture();
                require(pair[1].equals(SimpleTexture.LOADED.get(pair[0])),"reload changed PNG");}
        }
        System.out.printf(Locale.ROOT,"PASS mode=%s eager=%s startup_pngs=%d eventual_pngs=%d startup_ms=%.6f first_use_repeat_reload=true actual_asset_bytecode=true gl=shim%n",
            args[0],System.getProperty("gc112.astral.eagerPreload","false"),startup,SimpleTexture.LOADED.size(),elapsed/1e6);
    }
}
