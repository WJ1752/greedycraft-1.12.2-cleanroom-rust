import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/** Produces a compile-time SRG classpath from the installed Minecraft and Cleanroom binaries. */
public final class CompileClassPath extends Remapper {
    private static final String CLIENT = "binpatch/client/";
    private final Map<String,String> classes = new HashMap<>(), members = new HashMap<>();
    private final Map<String,List<String>> hierarchy = new HashMap<>();

    @Override public String map(String name) {return classes.getOrDefault(name,name);}
    private String find(String owner,String key) {
        String result=members.get(owner+" "+key);
        if(result!=null) return result;
        for(String parent:hierarchy.getOrDefault(owner,List.of())) {
            result=find(parent,key);
            if(result!=null) return result;
        }
        return null;
    }
    @Override public String mapMethodName(String owner,String name,String desc) {
        if(name.length()>3 || name.startsWith("<")) return name;
        String mapped=find(owner,name+" "+desc);
        return mapped==null?name:mapped;
    }
    @Override public String mapFieldName(String owner,String name,String desc) {
        String mapped=find(owner,name);
        return mapped==null?name:mapped;
    }
    private void readMappings(Path mapping) throws IOException {
        String owner=null;
        for(String line:Files.readAllLines(mapping)) {
            String[] parts=line.trim().split("\\s+");
            if(!line.startsWith("\t")) {owner=parts[0];classes.put(owner,parts[1]);}
            else {
                String key=owner+" "+parts[0]+(parts.length==3?" "+parts[1]:"");
                members.put(key,parts[parts.length-1]);
            }
        }
    }
    private static void addClasses(Map<String,byte[]> files,String path) throws IOException {
        try(ZipFile jar=new ZipFile(path)) {
            for(ZipEntry entry:Collections.list(jar.entries())) {
                String name=entry.getName();
                if(name.endsWith(".class") && !name.startsWith("META-INF/") && !name.equals("module-info.class")) {
                    try(InputStream data=jar.getInputStream(entry)) {files.put(name,data.readAllBytes());}
                }
            }
        }
    }
    private static void applyClientPatches(Map<String,byte[]> classes,String cleanroom) throws Exception {
        var decode=Class.forName("com.cleanroommc.util.patch.BinDelta").getDeclaredMethod("decode",byte[].class,byte[].class);
        decode.setAccessible(true);
        var digest=MessageDigest.getInstance("SHA-256");
        try(ZipFile jar=new ZipFile(cleanroom);
            ZipInputStream patches=new ZipInputStream(jar.getInputStream(jar.getEntry("binpatches.zip")))) {
            for(ZipEntry entry;(entry=patches.getNextEntry())!=null;) {
                if(!entry.getName().startsWith(CLIENT)) continue;
                String name=entry.getName().substring(CLIENT.length());
                if(name.endsWith(".add")) classes.put(name.substring(0,name.length()-4),patches.readAllBytes());
                else if(name.endsWith(".binpatch")) {
                    name=name.substring(0,name.length()-9);
                    byte[] original=classes.get(name), patch=patches.readAllBytes();
                    if(original==null || patch.length<32 || !Arrays.equals(Arrays.copyOf(patch,32),digest.digest(original)))
                        throw new IOException("Vanilla class does not match the installed Cleanroom patch for "+name);
                    classes.put(name,(byte[])decode.invoke(null,original,Arrays.copyOfRange(patch,32,patch.length)));
                } else if(name.endsWith("binpatch-removed.txt")) {
                    new String(patches.readAllBytes(),StandardCharsets.UTF_8).lines().forEach(classes::remove);
                }
            }
        }
    }
    public static void main(String[] args) throws Exception {
        CompileClassPath remapper=new CompileClassPath();
        remapper.readMappings(Path.of(args[0]));
        Map<String,byte[]> files=new TreeMap<>();
        addClasses(files,args[1]); addClasses(files,args[2]); applyClientPatches(files,args[2]);
        for(byte[] bytes:files.values()) {
            ClassReader reader=new ClassReader(bytes);
            List<String> parents=new ArrayList<>(Arrays.asList(reader.getInterfaces()));
            if(reader.getSuperName()!=null) parents.add(reader.getSuperName());
            remapper.hierarchy.put(reader.getClassName(),parents);
        }
        try(ZipOutputStream out=new ZipOutputStream(Files.newOutputStream(Path.of(args[3])))) {
            for(byte[] bytes:files.values()) {
                ClassReader reader=new ClassReader(bytes); ClassWriter writer=new ClassWriter(0);
                reader.accept(new ClassRemapper(writer,remapper),0);
                out.putNextEntry(new ZipEntry(remapper.map(reader.getClassName())+".class"));
                out.write(writer.toByteArray()); out.closeEntry();
            }
        }
    }
}
