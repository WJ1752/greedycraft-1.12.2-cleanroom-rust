package software.bernie.geckolib3.geo.raw.tree;

import java.util.HashMap;
import software.bernie.geckolib3.geo.raw.pojo.Bone;
import software.bernie.geckolib3.geo.raw.pojo.MinecraftGeometry;
import software.bernie.geckolib3.geo.raw.pojo.RawGeoModel;

/** A null result asks the unchanged original parser to handle unusual inputs. */
public final class HierarchyIndex {
    private HierarchyIndex() {}

    public static RawGeometryTree tryParse(RawGeoModel model) {
        if (model == null || model.getClass() != RawGeoModel.class) return null;
        MinecraftGeometry[] geometries = model.getMinecraftGeometry();
        if (geometries == null || geometries.length == 0 || geometries[0] == null
                || geometries[0].getClass() != MinecraftGeometry.class) return null;
        MinecraftGeometry geometry = geometries[0];
        Bone[] bones = geometry.getBones();
        // Above this bound, the original 10,000-failure watchdog can truncate a valid tree.
        if (bones == null || bones.length == 0 || bones.length > 10000) return null;
        int size = bones.length;
        HashMap<String, Integer> positions = new HashMap<>(size * 2);
        for (int i = 0; i < size; i++) {
            Bone bone = bones[i];
            if (bone == null || bone.getClass() != Bone.class
                    || positions.put(bone.getName(), i) != null) return null;
        }
        int[] parents = new int[size];
        for (int i = 0; i < size; i++) {
            String name = bones[i].getParent();
            if (name == null) parents[i] = -1;
            else {
                Integer parent = positions.get(name);
                if (parent == null) return null;
                parents[i] = parent;
            }
        }
        int[] rounds = new int[size];
        byte[] states = new byte[size];
        int[] path = new int[size];
        int maxRound = 0;
        for (int start = 0; start < size; start++) {
            int next = start;
            int length = 0;
            while (next != -1 && states[next] == 0) {
                states[next] = 1;
                path[length++] = next;
                next = parents[next];
            }
            if (next != -1 && states[next] == 1) return null; // Cycle: original warnings.
            while (length != 0) {
                int index = path[--length];
                int parent = parents[index];
                // Reverse sweeps visit children before their parent iff index > parent.
                rounds[index] = parent == -1 ? 0 : rounds[parent] + (index > parent ? 1 : 0);
                maxRound = Math.max(maxRound, rounds[index]);
                states[index] = 2;
            }
        }
        // Stable counting sort reproduces (sweep, descending original position) exactly.
        int[] offsets = new int[maxRound + 1];
        for (int round : rounds) offsets[round]++;
        int total = 0;
        for (int i = 0; i < offsets.length; i++) {
            int count = offsets[i];
            offsets[i] = total;
            total += count;
        }
        int[] order = new int[size];
        for (int i = size - 1; i >= 0; i--) order[offsets[rounds[i]]++] = i;
        RawGeometryTree tree = new RawGeometryTree();
        tree.properties = geometry.getProperties();
        HashMap<String, RawBoneGroup> byName = new HashMap<>(size * 2);
        for (int index : order) {
            Bone bone = bones[index];
            RawBoneGroup group = new RawBoneGroup(bone);
            if (parents[index] == -1) tree.topLevelBones.put(bone.getName(), group);
            else byName.get(bone.getParent()).children.put(bone.getName(), group);
            byName.put(bone.getName(), group);
        }
        return tree;
    }
}
