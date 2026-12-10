from pathlib import Path
import zipfile,json,re,hashlib,subprocess,shutil
from concurrent.futures import ThreadPoolExecutor
ROOT=Path(__file__).resolve().parents[4]
OUT=Path(__file__).resolve().parent
assert OUT==ROOT/'patches/resource-reload-speedup/inspection/audio'
MC=ROOT/'instance/versions/1.12.2/1.12.2.jar'
CR=ROOT/'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
MODS=ROOT/'instance/game/mods'
JAVAP=shutil.which('javap'); JAVA=shutil.which('java')
with zipfile.ZipFile(CR) as z:
    tsrg=z.read('deobf_data-1.12.2.tsrg').decode()
blocks={}; current=None
for line in tsrg.splitlines():
    if not line.startswith('\t'):
        parts=line.split(); current=parts[1]; blocks[current]={'obf':parts[0],'members':[]}
    elif current: blocks[current]['members'].append(line)
names=['net/minecraft/client/audio/SoundHandler','net/minecraft/client/audio/SoundManager','net/minecraft/client/resources/LanguageManager','net/minecraft/client/resources/Locale','net/minecraft/client/gui/FontRenderer','net/minecraft/client/util/SearchTreeManager','net/minecraft/client/util/SearchTree','net/minecraft/client/util/SuffixArray','net/minecraft/client/Minecraft','net/minecraft/client/resources/AbstractResourcePack','net/minecraft/client/resources/FallbackResourceManager','net/minecraft/client/audio/SoundList','net/minecraft/client/audio/SoundListSerializer','net/minecraft/client/audio/SoundEventAccessor','net/minecraft/client/audio/SoundRegistry','net/minecraft/client/resources/I18n']
jobs=[]
def add(group,jar,classes,verbose=False):
    for cls in classes:
        fn=OUT/'disassembly'/group/(cls.replace('/','.')+'.javap.txt')
        jobs.append((jar,cls,fn,verbose))
for name in names:
    if name in blocks:
        b=blocks[name]; add('minecraft',MC,[b['obf']])
        for inner in [name+'$1',name+'$2',name+'$SoundSystemStarterThread',name+'$SoundSystemStarterThread$1']:
            if inner in blocks: add('minecraft',MC,[blocks[inner]['obf']])
add('cleanroom',CR,['net.minecraftforge.client.ForgeHooksClient','net.minecraftforge.client.IReloadableResourceManager','net.minecraftforge.client.resource.ISelectiveResourceReloadListener','net.minecraftforge.client.resource.VanillaResourceType','net.minecraftforge.client.resource.SelectiveReloadStateHandler','net.minecraftforge.fml.client.FMLClientHandler','net.minecraftforge.fml.client.FMLClientHandler$1','net.minecraftforge.fml.common.FMLCommonHandler','net.minecraftforge.fml.common.asm.transformers.SoundEngineFixTransformer'])
specs={
'ResourceLoader-MC1.12.1-1.5.3.jar':('resourceloader',['lumien.resourceloader.ResourceLoader','lumien.resourceloader.loader.NormalResourceLoader','lumien.resourceloader.loader.OverridingResourceLoader','lumien.resourceloader.asm.ClassTransformer']),
'CustomMainMenu-MC1.12.2-2.0.9.1.jar':('custommainmenu',['lumien.custommainmenu.CustomMainMenu','lumien.custommainmenu.configuration.ConfigurationLoader','lumien.custommainmenu.configuration.Config','lumien.custommainmenu.handler.CMMEventHandler','lumien.custommainmenu.gui.GuiCustom','lumien.custommainmenu.lib.texts.TextResourceLocation','lumien.custommainmenu.lib.actions.ActionRefresh','lumien.custommainmenu.lib.textures.TextureResourceLocation','lumien.custommainmenu.handler.LoadTextureURL','lumien.custommainmenu.handler.LoadStringURL']),
'AmbientSounds_v3.1.5_mc1.12.2.jar':('ambientsounds',['com.creativemd.ambientsounds.'+n for n in ['AmbientSounds','AmbientSounds$1','AmbientSounds$2','AmbientSounds$3','AmbientEngine','AmbientEngine$1','AmbientEngine$2','AmbientSettings','AmbientSettings$1','AmbientSettings$2','AmbientSoundEngine','AmbientSoundEngine$1','AmbientSoundEngine$1$1','AmbientTickHandler','AmbientSound','AmbientSound$SoundStream']]),
'soundsystemreloader-1.0.0.jar':('soundsystemreloader',['its_meow.soundsystemreloader.SoundSystemReloader']),
'StellarCore-1.6.11.jar':('stellarcore',['github.kasuminova.stellarcore.mixin.minecraft.resources.MixinLocaleParsing','github.kasuminova.stellarcore.common.util.LanguageLineParser','github.kasuminova.stellarcore.mixin.minecraft.forge.MixinFMLLanguageLoading','github.kasuminova.stellarcore.mixin.resourceloader.MixinNormalResourceLoader','github.kasuminova.stellarcore.mixin.resourceloader.MixinOverridingResourceLoader','github.kasuminova.stellarcore.mixin.minecraft.resources.MixinAbstractResourcePack','github.kasuminova.stellarcore.client.resource.ZipEntryIndex']),
'OptiFine_1.12.2_HD_U_G5.jar':('optifine',['net.optifine.Lang','net.optifine.util.FontUtils','optifine.OptiFineClassTransformer'])}
for jar,(group,classes) in specs.items(): add(group,MODS/jar,classes,group=='stellarcore')
# Reuse the already reconstructed immutable input; verify it against the patch's own digest.
OF=MODS/'OptiFine_1.12.2_HD_U_G5.jar'
reused=ROOT/'patches/abyssalcraft-startup/.build/optifine.class'
with zipfile.ZipFile(OF) as z:
    expected=z.read('patch/ced.class.md5').decode().strip()
    actual=hashlib.md5(reused.read_bytes()).hexdigest()
    assert actual==expected,(actual,expected)
    opti_status={'ced':{'source':str(reused.relative_to(ROOT)),'md5':actual,'matches_bundled_md5':True}}
    # Only FontRenderer is replaced among the six requested audio/language/search classes.
    for cls in ['bip','cfa','cfb','cgx','cho','chm','cei']:
        patch='patch/'+cls+'.class.xdelta'
        opti_status[cls]={'patch_present':patch in z.namelist()}
        if patch not in z.namelist(): continue
        scratch=OUT/'optifine-reconstruction'; scratch.mkdir(exist_ok=True)
        with zipfile.ZipFile(MC) as m: (scratch/(cls+'.vanilla.class')).write_bytes(m.read(cls+'.class'))
        (scratch/(cls+'.xdelta')).write_bytes(z.read(patch))
        dest=scratch/(cls+'.class')
        subprocess.run([JAVA,'-cp',str(OF),'optifine.xdelta.GDiffPatcher',str(scratch/(cls+'.vanilla.class')),str(scratch/(cls+'.xdelta')),str(dest)],check=True,capture_output=True)
        digest=hashlib.md5(dest.read_bytes()).hexdigest(); wanted=z.read('patch/'+cls+'.class.md5').decode().strip()
        assert digest==wanted
        opti_status[cls].update(md5=digest,matches_bundled_md5=True)
        add('optifine-reconstructed',OF,[str(dest)])
add('optifine-reconstructed',OF,[str(reused)])
# Use filenames based on the actual class for class-file inputs.
for i,(jar,cls,fn,verbose) in enumerate(jobs):
    if cls.endswith('.class'): jobs[i]=(jar,cls,OUT/'disassembly/optifine-reconstructed'/(Path(cls).stem+'.javap.txt'),verbose)
def inspect(job):
    jar,cls,fn,verbose=job
    fn.parent.mkdir(parents=True,exist_ok=True)
    flags=['-c','-p','-s']+(['-v'] if verbose else [])
    p=subprocess.run([JAVAP,'-J-Dstdout.encoding=UTF-8','-classpath',str(jar),*flags,cls],capture_output=True,text=True,encoding='utf-8',errors='replace')
    header='Source JAR: '+str(jar.relative_to(ROOT))+'\nClass input: '+cls+'\nCommand options: javap '+' '.join(flags)+'\n\n'
    fn.write_text(header+p.stdout+p.stderr,encoding='utf-8',newline='\n')
    return {'jar':str(jar.relative_to(ROOT)),'class':cls if not cls.endswith('.class') else str(Path(cls).relative_to(ROOT)),'output':str(fn.relative_to(OUT)),'exit_code':p.returncode,'lines':len(p.stdout.splitlines())}
with ThreadPoolExecutor(max_workers=4) as pool: results=list(pool.map(inspect,jobs))
(OUT/'class-mappings.json').write_text(json.dumps({n:blocks[n] for n in names if n in blocks},indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
(OUT/'optifine-status.json').write_text(json.dumps(opti_status,indent=2)+'\n',encoding='utf-8')
(OUT/'disassembly-manifest.json').write_text(json.dumps(results,indent=2,ensure_ascii=False)+'\n',encoding='utf-8')
print(json.dumps({'outputs':len(results),'failures':[r for r in results if r['exit_code']],'optifine':opti_status},ensure_ascii=False))
