package net.minecraftforge.fluids;

public class Fluid {
    private final String name;
    public Fluid(String name) { this.name = name; }
    public String getName() { return name; }
    public int getTemperature() { return 1000; }
    public int getTemperature(FluidStack stack) { return getTemperature(); }
    @Override public String toString() { return name; }
}
