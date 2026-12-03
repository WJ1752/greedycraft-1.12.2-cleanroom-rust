package qa.flow;
import net.minecraft.world.WorldServer;
import net.minecraft.entity.player.EntityPlayerMP;
public final class FactoryScenario {
    public static void setup(WorldServer w,EntityPlayerMP p) {
        SmelteryLine.setup(w,p); PackFactory.setup(w,p); LateForge.setup(w,p); PowerLine.setup(w,p);
    }
    public static void tick(WorldServer w,int t) {
        SmelteryLine.tick(w,t); PackFactory.tick(w,t); LateForge.tick(w,t); PowerLine.tick(w,t);
    }
    public static void finish(WorldServer w) {
        int failures=0;
        try{SmelteryLine.finish(w);}catch(Throwable e){FlowQa.log("smeltery verification "+e);failures++;}
        try{PackFactory.finish(w);}catch(Throwable e){FlowQa.log("custom machine verification "+e);failures++;}
        try{LateForge.finish(w);}catch(Throwable e){FlowQa.log("forge verification "+e);failures++;}
        try{PowerLine.finish(w);}catch(Throwable e){FlowQa.log("reactor verification "+e);failures++;}
        if(failures>0)throw new IllegalStateException(failures+" groups failed acceptance");
    }
}
