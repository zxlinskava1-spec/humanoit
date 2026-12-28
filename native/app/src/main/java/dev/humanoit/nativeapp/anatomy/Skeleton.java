package dev.humanoit.nativeapp.anatomy;

import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.math.Mat4;
import dev.humanoit.nativeapp.math.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Deterministic generated skeleton, inverse bind matrices and anatomical proxies. */
public final class Skeleton {
    public static final int MAX_BONES = 48;

    public static final class Joint {
        public final String name;
        public final int parent;
        public final Vec3 restPosition;
        public final Mat4 inverseBind;
        public final boolean twistBone;
        public final String side; // "l", "r", or ""

        public Joint(String name, int parent, Vec3 restPosition, boolean twistBone, String side) {
            this.name = name;
            this.parent = parent;
            this.restPosition = restPosition;
            this.inverseBind = Mat4.translation(-restPosition.x, -restPosition.y, -restPosition.z);
            this.twistBone = twistBone;
            this.side = side;
        }
    }

    public static final class Proxy {
        public final String name;
        public final String bone;
        public final String nextBone;
        public final String region;
        public final float radius;
        public final boolean limb;

        public Proxy(String name, String bone, String nextBone, String region, float radius, boolean limb) {
            this.name = name;
            this.bone = bone;
            this.nextBone = nextBone;
            this.region = region;
            this.radius = radius;
            this.limb = limb;
        }
    }

    public final PresetData.Profile profile;
    public final List<Joint> joints = new ArrayList<>();
    public final Map<String, Integer> index = new HashMap<>();
    public final List<Proxy> proxies = new ArrayList<>();
    public MeshData mesh;

    public Skeleton(PresetData.Profile profile) {
        this.profile = profile;
    }

    public int addJoint(String name, String parentName, Vec3 restPosition, boolean twistBone, String side) {
        int parent = parentName == null ? -1 : index.get(parentName);
        int id = joints.size();
        joints.add(new Joint(name, parent, restPosition, twistBone, side));
        index.put(name, id);
        return id;
    }

    public int idx(String name) {
        Integer i = index.get(name);
        if (i == null) throw new IllegalArgumentException("Missing bone: " + name);
        return i;
    }

    public void addProxy(String name, String bone, String nextBone, String region, float radius, boolean limb) {
        proxies.add(new Proxy(name, bone, nextBone, region, radius, limb));
    }

    public int boneCount() { return joints.size(); }
}
