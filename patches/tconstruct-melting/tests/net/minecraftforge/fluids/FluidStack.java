package net.minecraftforge.fluids;

import net.minecraft.nbt.NBTTagCompound;

public class FluidStack {
    private final Fluid fluid;
    public int amount;
    public NBTTagCompound tag;
    public FluidStack(Fluid fluid, int amount) { this.fluid = fluid; this.amount = amount; }
    public FluidStack(FluidStack stack, int amount) {
        this(stack.fluid, amount);
        tag = stack.tag == null ? null : stack.tag.func_74737_b();
    }
    public Fluid getFluid() { return fluid; }
    public FluidStack copy() { return new FluidStack(this, amount); }
    public String getUnlocalizedName() { return fluid.getName(); }
    @Override public String toString() { return fluid.getName() + ":" + amount + (tag == null ? "" : tag); }
}
