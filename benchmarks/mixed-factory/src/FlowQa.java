package qa.flow;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

@Mod(modid="gc112factorybench", name="GreedyCraft mixed factory benchmark", version="1", clientSideOnly=true, acceptableRemoteVersions="*")
@Mod.EventBusSubscriber(modid="gc112factorybench", value=Side.CLIENT)
public final class FlowQa {
    private static final String SAVE="gc112-mixed-factory";
    private static final boolean ENABLED="1".equals(System.getenv("GC112_FACTORY_BENCHMARK")) && new File(".gc112-benchmark-instance").isFile();
    private static final String SUITE=System.getenv("GC112_MACHINE_SUITE");
    private static final String VISIBLE_GATE=System.getenv("GC112_QA_VISIBLE_GATE");
    private static final String WORLD_GATE=System.getenv("GC112_QA_WORLD_GATE");
    private static final boolean GAMEPLAY_MEMORY="1".equals(System.getenv("GC112_QA_GAMEPLAY_MEMORY"));
    private static boolean workloadFinished;
    private static MachineSuite machines;
    private static final Map<String,ArrayList<Long>> frames=new LinkedHashMap<>(), ticks=new LinkedHashMap<>();
    private static volatile boolean ready, finished;
    private static volatile String stage="arrival";
    private static volatile float yaw;
    private static boolean opened, reported, menuSeen;
    private static long openedAt, lastFrame, tickStart;
    private static String frameStage="", clientStage="";
    private static int age, work, checks, missing, inspect;

    public static synchronized void log(String line) {
        try(FileWriter out=new FileWriter("mixed-factory-results.txt",true)) {out.write(line+"\n");}
        catch(IOException e){throw new IllegalStateException(e);}
    }
    private static void report(String kind,Map<String,ArrayList<Long>> metrics) {
        for(Map.Entry<String,ArrayList<Long>> entry:metrics.entrySet()) {
            ArrayList<Long> values=entry.getValue(); Collections.sort(values);
            int n=values.size(), slow=0; double total=0;
            for(long ns:values) {total+=ns/1e6; if(ns>50_000_000L) slow++;}
            String summary=String.format(Locale.ROOT,"%s %s n=%d mean=%.2f p95=%.2f p99=%.2f max=%.2f over50=%d",
                    kind,entry.getKey(),n,total/n,values.get((int)Math.ceil(.95*n)-1)/1e6,
                    values.get((int)Math.ceil(.99*n)-1)/1e6,values.get(n-1)/1e6,slow);
            if(kind.equals("FRAME")) summary+=String.format(Locale.ROOT," sampledSeconds=%.2f perMin=%.2f",total/1000,60000*slow/total);
            log(summary);
        }
    }
    private static synchronized void sample(Map<String,ArrayList<Long>> metrics,String phase,long ns) {
        metrics.computeIfAbsent(phase,k->new ArrayList<>()).add(ns);
    }
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if(!ENABLED || !ready || finished || event.phase!=TickEvent.Phase.END) return;
        long now=System.nanoTime(); String phase=stage;
        if(phase.equals(frameStage) && lastFrame!=0) sample(frames,phase,now-lastFrame);
        frameStage=phase; lastFrame=now;
    }
    private static void checkJei() {
        mezz.jei.ingredients.IngredientFilter filter = mezz.jei.Internal.getIngredientFilter();
        String previous = filter.getFilterText();
        try {
            filter.setFilterText("&diamond");
            for (Object value : filter.getFilteredIngredients()) {
                if (value instanceof net.minecraft.item.ItemStack && ((net.minecraft.item.ItemStack) value).func_77973_b() == net.minecraft.init.Items.field_151045_i) {
                    log("JEI_SEARCH minecraft:diamond PASS");
                    return;
                }
            }
            throw new IllegalStateException("Expected JEI resource-id search to include minecraft:diamond");
        } finally {filter.setFilterText(previous);}
    }
    private static void fail(Throwable e){log("FAIL "+e);e.printStackTrace();finished=true;}
    private static void reportCoverage(Minecraft mc) {
        if(checks>0) log("COVERAGE "+clientStage+" chunks_missing="+missing+"/"+checks+" mesh="+mc.field_71438_f.func_72735_c());
        checks=0; missing=0;
    }
    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if(!ENABLED || event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.func_71410_x();
        if(finished) {
            if(!reported) {synchronized(FlowQa.class){reportCoverage(mc);report("FRAME",frames);report("TICK",ticks);log("END");reported=true;}}
            mc.func_71400_g();return;
        }
        try {
            if(!opened && mc.field_71441_e==null && mc.field_71462_r!=null && mc.field_71462_r.getClass().getName().toLowerCase(Locale.ROOT).contains("mainmenu")) {
                if (!menuSeen) {
                    mc.field_71474_y.field_82881_y=false;
                    if(mc.field_71443_c!=1920 || mc.field_71440_d!=1080) throw new IllegalStateException("Expected 1920x1080 framebuffer, got "+mc.field_71443_c+"x"+mc.field_71440_d);
                    log("menu framebuffer=1920x1080 cap="+mc.field_71474_y.field_74350_i);
                    menuSeen=true;
                }
                if (VISIBLE_GATE != null && !VISIBLE_GATE.trim().isEmpty() && !new File(VISIBLE_GATE).isFile()) return;
                opened=true; openedAt=System.nanoTime();
                if ("1".equals(System.getenv("GC112_QA_MENU_ONLY"))) { mc.func_71400_g(); return; }
                WorldSettings settings=null;
                if(!new File("saves/"+SAVE+"/level.dat").isFile()) {
                    WorldType type=WorldType.func_77130_a("BIOMESOP");
                    if(type==null) throw new IllegalStateException("Missing Biomes O' Plenty world type");
                    settings=new WorldSettings(286612L,GameType.CREATIVE,true,false,type).func_77166_b();
                }
                mc.func_71371_a(SAVE,SAVE,settings);
            }
            if(!opened || mc.field_71441_e==null || mc.field_71439_g==null) return;
            MemoryTelemetry.sample(mc,stage);
            if(GAMEPLAY_MEMORY) GameplayMemory.clientTick(mc);
            TransportStructures.clientTick(mc.field_71439_g);
            PortalStructures.clientTick(mc.field_71439_g);
            VanillaEndCoverage.clientTick(mc.field_71439_g);
            if (!ready) {
                mc.func_147108_a(null);
                log("menu_to_player_ms=" + (System.nanoTime() - openedAt) / 1_000_000
                        + " framebuffer=" + mc.field_71443_c + "x" + mc.field_71440_d);
                checkJei();
                ready = true;
            }
            String phase=stage;
            if(!phase.equals(clientStage)) {
                reportCoverage(mc); clientStage=phase; log("client phase "+phase+" cap="+mc.field_71474_y.field_74350_i);
            }
            if(phase.startsWith("plant")) {
                mc.field_71439_g.field_70177_z=mc.field_71439_g.field_70126_B=yaw;
                mc.field_71439_g.field_70125_A=mc.field_71439_g.field_70127_C=17;
            }
            if(++inspect%4==0) {
                int cx=mc.field_71439_g.field_70176_ah, cz=mc.field_71439_g.field_70164_aj;
                for(int x=-2;x<=2;x++) for(int z=-2;z<=2;z++) {checks++; if(mc.field_71441_e.func_72863_F().func_186026_b(cx+x,cz+z)==null)missing++;}
            }
        } catch(Throwable e){fail(e);}
    }
    private static void camera(EntityPlayerMP player,double x,double y,double z,float angle) {
        yaw=angle;player.field_71075_bZ.field_75100_b=true;player.func_71016_p();player.field_71135_a.func_147364_a(x,y,z,angle,17);
    }
    private static void phase(String name){stage=name; age=0; log("server phase "+stage);}
    private static void build(WorldServer world,EntityPlayerMP player) {
        // Existing saves can contain an older plant in this area of the isolated copy.
        for(int x=-166;x<=-72;x++) for(int z=307;z<=396;z++) for(int y=165;y<=188;y++) {
            BlockPos pos=new BlockPos(x,y,z);
            if(world.func_180495_p(pos).func_177230_c()!=Blocks.field_150350_a) {
                if(world.func_175625_s(pos)!=null) world.func_175713_t(pos);
                world.func_180501_a(pos,Blocks.field_150350_a.func_176223_P(),2);
            }
        }
        for(EntityItem drop:world.func_72872_a(EntityItem.class,new AxisAlignedBB(-168,120,305,-68,195,399))) drop.func_70106_y();
        FactoryScenario.setup(world,player);
    }
    @SubscribeEvent public static void server(TickEvent.ServerTickEvent event) {
        if(!ENABLED || !ready || finished) return;
        if(event.phase==TickEvent.Phase.START){tickStart=System.nanoTime();return;}
        if(tickStart!=0)sample(ticks,stage,System.nanoTime()-tickStart);
        try {
            MinecraftServer server=FMLCommonHandler.instance().getMinecraftServerInstance();
            WorldServer world=server.func_71218_a(0);
            if(server.func_184103_al().func_181057_v().isEmpty()) return;
            EntityPlayerMP player=server.func_184103_al().func_181057_v().get(0);
            if (WORLD_GATE != null && !WORLD_GATE.trim().isEmpty() && !new File(WORLD_GATE).isFile()) return;
            if(workloadFinished) {
                if(!stage.equals(GameplayMemory.phase())) phase(GameplayMemory.phase());
                if(GameplayMemory.update(server,player)) finished=true;
                return;
            }
            if (SUITE != null && !"mixed".equals(SUITE)) {
                if (machines == null) {
                    String registryCases = System.getenv("GC112_QA_REGISTRY_CASES");
                    if (registryCases != null && !registryCases.trim().isEmpty()) {
                        RuntimeRegistryAudit.write(new File(registryCases), new File("runtime-registry-audit.xml"));
                    }
                    Map<String,MachineSuite.Scenario> catalog = new LinkedHashMap<>();
                    catalog.put("modular", ModularAll::run);
                    catalog.put("technology", TechAll::run);
                    catalog.put("magic", MagicAll::run);
                    catalog.put("altars", AdditionalAltars::run);
                    catalog.put(SummoningAltars.GROUP, SummoningAltars::run);
                    catalog.put(RitualVariantsCoverage.GROUP, RitualVariantsCoverage::run);
                    catalog.put(AbyssalLifeCoverage.GROUP, AbyssalLifeCoverage::run);
                    catalog.put("networks", NetworkAll::run);
                    catalog.put(NetworkStructures.GROUP, NetworkStructures::run);
                    catalog.put("storage", StorageAll::run);
                    catalog.put("forestry-foundry", BioFoundryAll::run);
                    catalog.put("forestry-extra", ForestryExtra::run);
                    catalog.put(ForestryModesCoverage.GROUP, ForestryModesCoverage::run);
                    catalog.put(ForestryRemainingCoverage.GROUP, ForestryRemainingCoverage::run);
                    catalog.put(ForestryLifecycleCoverage.GROUP, ForestryLifecycleCoverage::run);
                    catalog.put(ForestryLifecycleCoverage.SWARM_GROUP, ForestryLifecycleCoverage::runSwarm);
                    catalog.put("transport", TransportAll::run);
                    catalog.put(PortalStructures.GROUP, PortalStructures::run);
                    catalog.put("vanilla-structures", VanillaStructures::run);
                    catalog.put("draconic-structures", DraconicStructures::run);
                    catalog.put(LinkedStorage.GROUP, LinkedStorage::run);
                    catalog.put(AutomationLinks.GROUP, AutomationLinks::run);
                    catalog.put(TechnicalFunctional.GROUP, TechnicalFunctional::run);
                    catalog.put(TechnicalCoverage.GROUP, TechnicalCoverage::run);
                    catalog.put(ExtraUtilitiesFunctional.GROUP, ExtraUtilitiesFunctional::run);
                    catalog.put(MagicFunctional.GROUP, MagicFunctional::run);
                    catalog.put(MagicCoverage.GROUP, MagicCoverage::run);
                    catalog.put(AstralCoverage.GROUP, AstralCoverage::run);
                    catalog.put(MirrorCoverage.GROUP, MirrorCoverage::run);
                    catalog.put(BotanicCoverage.GROUP, BotanicCoverage::run);
                    catalog.put(BotanicAltars.GROUP, BotanicAltars::run);
                    catalog.put(FluxCoverage.GROUP, FluxCoverage::run);
                    catalog.put(ExtraUtilitiesRainbow.GROUP, ExtraUtilitiesRainbow::run);
                    catalog.put(MekanismTransportCoverage.GROUP, MekanismTransportCoverage::run);
                    catalog.put(VanillaEndCoverage.GROUP, VanillaEndCoverage::run);
                    catalog.put(XNetCoverage.GROUP, XNetCoverage::run);
                    catalog.put(AstralInfrastructureCoverage.GROUP, AstralInfrastructureCoverage::run);
                    catalog.put(RFToolsInfrastructureCoverage.GROUP, RFToolsInfrastructureCoverage::run);
                    catalog.put(BloodInfrastructureCoverage.GROUP, BloodInfrastructureCoverage::run);
                    catalog.put(AE2InfrastructureCoverage.GROUP, AE2InfrastructureCoverage::run);
                    catalog.put(ThaumicInfrastructureCoverage.GROUP, ThaumicInfrastructureCoverage::run);
                    catalog.put(EmcInfrastructureCoverage.GROUP, EmcInfrastructureCoverage::run);
                    catalog.put(ThaumicVoidCoverage.GROUP, ThaumicVoidCoverage::run);
                    catalog.put(LogisticsCoverage.GROUP, LogisticsCoverage::run);
                    machines = new MachineSuite(SUITE, catalog);
                }
                if (machines.update(world, player)) {log("SUITES_FINISHED");if(GAMEPLAY_MEMORY)workloadFinished=true;else finished=true;}
                return;
            }
            age++;
            switch(stage) {
                case "arrival":
                    if(age==220){world.func_82736_K().func_82764_b("doDaylightCycle","false");world.func_82736_K().func_82764_b("doWeatherCycle","false");
                        world.func_72877_b(6000);world.func_72912_H().func_76084_b(false);world.func_72912_H().func_76069_a(false);
                        camera(player,-122.5,184,309.5,0);phase("awaitFixture");}
                    return;
                case "awaitFixture": if(age==60){build(world,player);phase("plantFormation");}return;
                case "plantFormation": if(age==400)phase("plantIdle");return;
                case "plantIdle": if(age==300)phase("plantStationary");return;
                default:
                    work++;
                    if(work>600 && work<=1200 && work%4==0){double angle=(work-600)*Math.PI/300;
                        double x=-121+29*Math.sin(angle),z=348-23*Math.cos(angle);camera(player,x,179,z,(float)Math.toDegrees(Math.atan2(x+121,348-z)));}
                    FactoryScenario.tick(world,work);
                    if(work==600)phase("plantWalk");
                    if(work==1200){camera(player,-122.5,184,309.5,0);phase("plantBlocked");}
                    if(work==1440)phase("plantRecovery");
                    if(work==1800){FactoryScenario.finish(world);log("PASS");if(GAMEPLAY_MEMORY)workloadFinished=true;else finished=true;}
            }
        } catch(Throwable e){fail(e);}
    }
}
