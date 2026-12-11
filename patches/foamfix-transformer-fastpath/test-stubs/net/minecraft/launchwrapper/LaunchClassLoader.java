package net.minecraft.launchwrapper;
import java.net.*;
import java.io.*;
public class LaunchClassLoader extends URLClassLoader {
    public LaunchClassLoader(URL[] urls) { super(urls, ClassLoader.getPlatformClassLoader()); }
    public byte[] getClassBytes(String name) throws IOException {
        try (InputStream in = getResourceAsStream(name.replace('.', '/') + ".class")) {
            return in == null ? null : in.readAllBytes();
        }
    }
}
