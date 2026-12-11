"""Small test-only game services; never packaged in a runtime JAR."""
from pathlib import Path


def listener_fixtures(folder: Path):
    sources = {
        'net/minecraft/client/renderer/texture/TextureMap.java': '''
package net.minecraft.client.renderer.texture;
public class TextureMap {
    private final int id; public TextureMap(int id) { this.id = id; }
    public int func_110552_b() { return id; }
}''',
        'net/minecraft/client/renderer/GlStateManager.java': '''
package net.minecraft.client.renderer;
public final class GlStateManager {
    public static void func_179144_i(int id) { org.lwjgl.opengl.GL11.glBindTexture(3553, id); }
}''',
        'net/minecraft/client/gui/GuiScreen.java': '''
package net.minecraft.client.gui; public class GuiScreen {}''',
        'net/minecraft/client/gui/GuiMainMenu.java': '''
package net.minecraft.client.gui; public class GuiMainMenu extends GuiScreen {}''',
        'net/minecraftforge/client/event/TextureStitchEvent.java': '''
package net.minecraftforge.client.event;
import net.minecraft.client.renderer.texture.TextureMap;
public class TextureStitchEvent {
    public static class Post {
        private final TextureMap map; public Post(TextureMap map) { this.map = map; }
        public TextureMap getMap() { return map; }
    }
}''',
        'net/minecraftforge/client/event/GuiOpenEvent.java': '''
package net.minecraftforge.client.event;
import net.minecraft.client.gui.GuiScreen;
public class GuiOpenEvent {
    private final GuiScreen gui; public GuiOpenEvent(GuiScreen gui) { this.gui = gui; }
    public GuiScreen getGui() { return gui; }
}''',
        'io/github/phantamanta44/mekores/CommonProxy.java': '''
package io.github.phantamanta44.mekores;
public class CommonProxy {
    public int caches, menus;
    public void cacheOreColours() { caches++; } public void gameInit() { menus++; }
}''',
        'io/github/phantamanta44/mekores/MekOres.java': '''
package io.github.phantamanta44.mekores;
import org.apache.logging.log4j.Logger;
public class MekOres {
    public static final CommonProxy PROXY = new CommonProxy();
    public static int errors;
    public static final Logger LOGGER = (Logger) java.lang.reflect.Proxy.newProxyInstance(
        Logger.class.getClassLoader(), new Class<?>[] {Logger.class}, (p, m, a) -> {
            if (m.getName().equals("error")) errors++;
            return m.getReturnType() == boolean.class ? Boolean.FALSE : null;
        });
}''',
    }
    result = []
    for name, text in sources.items():
        p = folder / name; p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text + '\n', encoding='utf-8'); result.append(p)
    return result
