package dev.humanoit.nativeapp.anatomy;

/** Interleaved-free attribute arrays for the GPU dual-quaternion skin shader. */
public final class MeshData {
    public final float[] positions;   // xyz per vertex
    public final float[] normals;     // xyz per vertex
    public final float[] joints;      // 4 joint indices per vertex
    public final float[] weights;     // 4 weights per vertex (sum to 1)
    public final short[] indices;

    public MeshData(float[] positions, float[] normals, float[] joints, float[] weights, short[] indices) {
        this.positions = positions;
        this.normals = normals;
        this.joints = joints;
        this.weights = weights;
        this.indices = indices;
    }

    public int vertexCount() { return positions.length / 3; }
    public int triangleCount() { return indices.length / 3; }
}
