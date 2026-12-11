package net.minecraftforge.fml.common.asm.transformers.deobf;

import com.google.common.collect.BiMap;

public final class RemapperFastPrefix {
    private static volatile BiMap<String, String> cachedRef;
    private static volatile String[] cachedPrefixes;

    private RemapperFastPrefix() {}

    private static String[] extractPrefixes(BiMap<String, String> ref) {
        String[] tmp = new String[16];
        int count = 0;
        for (String key : ref.keySet()) {
            if (key == null) continue;
            int slash = key.indexOf('/');
            if (slash <= 0) continue;
            boolean dup = false;
            for (int i = 0; i < count; i++) {
                String p = tmp[i];
                if (p.length() == slash && key.regionMatches(0, p, 0, slash)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                if (count == tmp.length) {
                    String[] grown = new String[tmp.length * 2];
                    System.arraycopy(tmp, 0, grown, 0, count);
                    tmp = grown;
                }
                tmp[count++] = key.substring(0, slash);
            }
        }
        String[] out = new String[count];
        System.arraycopy(tmp, 0, out, 0, count);
        return out;
    }

    public static String mapFast(BiMap<String, String> map, String typeName) {
        if (map == null || map.isEmpty() || typeName == null) return typeName;
        int slash = typeName.indexOf('/');
        if (slash > 0) {
            BiMap<String, String> ref = cachedRef;
            String[] prefixes = cachedPrefixes;
            if (ref != map || prefixes == null) {
                synchronized (RemapperFastPrefix.class) {
                    if (cachedRef != map || cachedPrefixes == null) {
                        prefixes = extractPrefixes(map);
                        cachedPrefixes = prefixes;
                        cachedRef = map;
                    } else {
                        prefixes = cachedPrefixes;
                    }
                }
            }
            boolean matched = false;
            for (int i = 0; i < prefixes.length; i++) {
                String prefix = prefixes[i];
                if (prefix.length() == slash && typeName.regionMatches(0, prefix, 0, slash)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) return typeName;
        }
        String mapped = map.get(typeName);
        if (mapped != null) return mapped;
        int dollar = typeName.lastIndexOf('$');
        if (dollar > -1) {
            String outer = typeName.substring(0, dollar);
            String mappedOuter = mapFast(map, outer);
            if (mappedOuter != outer) return mappedOuter + '$' + typeName.substring(dollar + 1);
            return typeName;
        }
        return typeName;
    }
}
