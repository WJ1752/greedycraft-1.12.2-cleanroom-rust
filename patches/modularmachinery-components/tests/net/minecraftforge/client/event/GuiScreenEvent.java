package net.minecraftforge.client.event;

import net.minecraft.client.gui.GuiScreen;

/** Test-only named Forge API; the production methods and subscriptions are unchanged. */
public class GuiScreenEvent {
    public static class MouseInputEvent {
        private final GuiScreen gui;
        MouseInputEvent(GuiScreen gui) { this.gui = gui; }
        public GuiScreen getGui() { return gui; }
        public static class Pre extends MouseInputEvent {
            public Pre(GuiScreen gui) { super(gui); }
        }
        public static class Post extends MouseInputEvent {
            public Post(GuiScreen gui) { super(gui); }
        }
    }
}
