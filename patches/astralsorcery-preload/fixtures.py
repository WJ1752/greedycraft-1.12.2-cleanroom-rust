"""Only replace the Minecraft/GL environment; run actual Astral asset bytecode and PNGs."""
SOURCES = {
'net/minecraft/util/ResourceLocation.java': '''package net.minecraft.util;
public class ResourceLocation { public final String path; public ResourceLocation(String path) { this.path=path; }
public ResourceLocation(String domain,String path) { this(domain+":"+path); } public String toString(){return path;} }''',
'net/minecraft/client/resources/IResourceManager.java': 'package net.minecraft.client.resources; public interface IResourceManager {}',
'net/minecraft/client/resources/IResourceManagerReloadListener.java': '''package net.minecraft.client.resources;
public interface IResourceManagerReloadListener { void func_110549_a(IResourceManager manager); }''',
'net/minecraft/client/Minecraft.java': '''package net.minecraft.client;
import net.minecraft.client.resources.IResourceManager;
public class Minecraft { static final Minecraft INSTANCE=new Minecraft();
public static Minecraft func_71410_x(){return INSTANCE;} public IResourceManager func_110442_L(){return null;} }''',
'net/minecraft/client/renderer/texture/ITextureObject.java': '''package net.minecraft.client.renderer.texture;
import net.minecraft.client.resources.IResourceManager;
public interface ITextureObject { int func_110552_b(); void func_110551_a(IResourceManager manager) throws java.io.IOException; }''',
'net/minecraft/client/renderer/texture/SimpleTexture.java': '''package net.minecraft.client.renderer.texture;
import java.util.*; import java.util.zip.*; import java.io.*; import javax.imageio.ImageIO;
import net.minecraft.util.ResourceLocation; import net.minecraft.client.resources.IResourceManager;
public class SimpleTexture implements ITextureObject {
public static final Map<String,String> LOADED=new TreeMap<String,String>(); public static int loads;
final String path; final int id; public SimpleTexture(ResourceLocation path){this.path=path.toString();this.id=++loads;}
public int func_110552_b(){return id;}
public void func_110551_a(IResourceManager manager) throws IOException {
String name="assets/"+path.replace(':','/');
try(ZipFile jar=new ZipFile(System.getProperty("fixture.jar"))){
ZipEntry entry=jar.getEntry(name); if(entry==null)throw new IOException("Missing "+name);
byte[] bytes; try(InputStream in=jar.getInputStream(entry); ByteArrayOutputStream out=new ByteArrayOutputStream()){
byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);bytes=out.toByteArray();}
java.awt.image.BufferedImage image=ImageIO.read(new ByteArrayInputStream(bytes));
if(image==null || image.getWidth()<1 || image.getHeight()<1)throw new IOException("Invalid PNG "+name);
try{StringBuilder hash=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
hash.append(String.format(java.util.Locale.ROOT,"%02x",b&255));LOADED.put(path,hash.toString());}
catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}
image.flush();} }
}''',
'net/minecraft/client/renderer/texture/DynamicTexture.java': '''package net.minecraft.client.renderer.texture;
public class DynamicTexture implements ITextureObject { public int func_110552_b(){return -1;}
public void func_110551_a(net.minecraft.client.resources.IResourceManager manager){} }''',
'net/minecraft/client/renderer/texture/TextureUtil.java': '''package net.minecraft.client.renderer.texture;
public class TextureUtil { public static final DynamicTexture field_111001_a=new DynamicTexture(); }''',
'org/lwjgl/opengl/GL11.java': '''package org.lwjgl.opengl;
public class GL11 { public static int binds; public static void glBindTexture(int target,int id){
if(id<0)throw new AssertionError("Missing texture fallback bound");binds++;} public static void glDeleteTextures(int id){} }''',
'hellfirepvp/astralsorcery/AstralSorcery.java': '''package hellfirepvp.astralsorcery;
public class AstralSorcery { public static final org.apache.logging.log4j.Logger log=org.apache.logging.log4j.LogManager.getLogger("astral-test");
public static boolean isRunningInDevEnvironment(){return false;} }''',
'hellfirepvp/astralsorcery/common/data/config/Config.java': '''package hellfirepvp.astralsorcery.common.data.config;
public class Config { public static boolean clientPreloadTextures=true; }''',
'hellfirepvp/astralsorcery/client/ClientScheduler.java': '''package hellfirepvp.astralsorcery.client;
public class ClientScheduler { public static long getClientTick(){return 123L;} }''',
'hellfirepvp/astralsorcery/client/sky/RenderSkybox.java': '''package hellfirepvp.astralsorcery.client.sky;
public class RenderSkybox { public static void resetAstralSkybox(){} }''',
'hellfirepvp/astralsorcery/client/util/obj/WavefrontObject.java': '''package hellfirepvp.astralsorcery.client.util.obj;
public class WavefrontObject { public WavefrontObject(net.minecraft.util.ResourceLocation path){} }''',
}


def write(root):
    for name, text in SOURCES.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
