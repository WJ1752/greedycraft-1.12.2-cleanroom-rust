package hellfirepvp.modularmachinery.client.util;

/** Counts real drawInfo zoom calls without creating an OpenGL context. */
public class DynamicMachineRenderContext {
    public int zoomInCalls;
    public int zoomOutCalls;
    public void zoomIn() { zoomInCalls++; }
    public void zoomOut() { zoomOutCalls++; }
}
