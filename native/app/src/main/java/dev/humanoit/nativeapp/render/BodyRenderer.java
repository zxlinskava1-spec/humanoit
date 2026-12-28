package dev.humanoit.nativeapp.render;

import android.content.Context;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.view.MotionEvent;

import dev.humanoit.nativeapp.anatomy.MeshData;
import dev.humanoit.nativeapp.anatomy.Pose;
import dev.humanoit.nativeapp.anatomy.Skeleton;
import dev.humanoit.nativeapp.anatomy.SkeletonGenerator;
import dev.humanoit.nativeapp.core.SkinBakeCache;
import dev.humanoit.nativeapp.core.SoftTissueSettings;
import dev.humanoit.nativeapp.core.TierGovernor;
import dev.humanoit.nativeapp.math.Mat4;
import dev.humanoit.nativeapp.math.Vec3;
import dev.humanoit.nativeapp.physics.DualQuaternionSkinner;
import dev.humanoit.nativeapp.physics.SolvePipeline;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Native OpenGL ES 2.0 renderer. No WebView and no web/legacy mesh: the body comes only from
 * SkeletonGenerator and is skinned on the GPU with dual-quaternion linear blending.
 */
public final class BodyRenderer implements GLSurfaceView.Renderer {
    private static final int MAX_BONES = 48;
    private static final int BODY_STRIDE = 4 * 4; // aJoints + aWeights

    private static final String VERTEX_SHADER =
            "#version 300 es\n" +
            "precision highp float;\n" +
            "uniform mat4 uMvp;\n" +
            "uniform vec4 uReal[48];\n" +
            "uniform vec4 uDual[48];\n" +
            "uniform vec3 uIndentCenter;\n" +
            "uniform vec3 uIndentNormal;\n" +
            "uniform float uIndentDepth;\n" +
            "uniform float uIndentRadius;\n" +
            "in vec4 aPos;\n" +
            "in vec3 aNormal;\n" +
            "in vec4 aJoints;\n" +
            "in vec4 aWeights;\n" +
            "out vec3 vNormal;\n" +
            "out vec3 vWorld;\n" +
            "vec3 qrot(vec4 q, vec3 v) {\n" +
            "  return v + 2.0 * cross(q.xyz, cross(q.xyz, v) + q.w * v);\n" +
            "}\n" +
            "void main() {\n" +
            "  vec4 real = vec4(0.0);\n" +
            "  vec4 dual = vec4(0.0);\n" +
            "  int ref = int(clamp(aJoints.x, 0.0, 47.0) + 0.5);\n" +
            "  float wsum = 0.0;\n" +
            "  for (int k = 0; k < 4; k++) {\n" +
            "    float w = aWeights[k];\n" +
            "    if (w > 0.0) {\n" +
            "      int j = int(clamp(aJoints[k], 0.0, 47.0) + 0.5);\n" +
            "      float sign = dot(uReal[ref], uReal[j]) < 0.0 ? -1.0 : 1.0;\n" +
            "      real += w * sign * uReal[j];\n" +
            "      dual += w * sign * uDual[j];\n" +
            "      wsum += w;\n" +
            "    }\n" +
            "  }\n" +
            "  if (wsum > 0.000001) { real /= wsum; dual /= wsum; }\n" +
            "  float len = length(real);\n" +
            "  if (len < 0.000001) { real = vec4(1.0, 0.0, 0.0, 0.0); dual = vec4(0.0); len = 1.0; }\n" +
            "  real /= len; dual /= len;\n" +
            "  vec3 t = 2.0 * (real.w * dual.xyz - dual.w * real.xyz + cross(real.xyz, dual.xyz));\n" +
            "  vec3 world = qrot(real, aPos.xyz) + t;\n" +
            "  vec3 n = qrot(real, aNormal);\n" +
            "  float influence = 1.0 - smoothstep(0.0, uIndentRadius, distance(world, uIndentCenter));\n" +
            "  world += uIndentNormal * uIndentDepth * influence;\n" +
            "  vWorld = world;\n" +
            "  vNormal = n;\n" +
            "  gl_Position = uMvp * vec4(world, 1.0);\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "#version 300 es\n" +
            "precision mediump float;\n" +
            "in vec3 vNormal;\n" +
            "in vec3 vWorld;\n" +
            "uniform vec3 uCam;\n" +
            "uniform float uSoftness;\n" +
            "out vec4 fragColor;\n" +
            "void main() {\n" +
            "  vec3 N = normalize(vNormal);\n" +
            "  vec3 L = normalize(vec3(0.35, 0.85, 0.55));\n" +
            "  vec3 V = normalize(uCam - vWorld);\n" +
            "  float diff = max(dot(N, L), 0.0);\n" +
            "  vec3 H = normalize(L + V);\n" +
            "  float spec = pow(max(dot(N, H), 0.0), 48.0) * 0.22;\n" +
            "  vec3 skin = mix(vec3(0.72, 0.55, 0.44), vec3(0.84, 0.66, 0.54), uSoftness);\n" +
            "  vec3 col = skin * (0.24 + 0.76 * diff) + vec3(1.0, 0.92, 0.84) * spec;\n" +
            "  float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0) * 0.20;\n" +
            "  col += vec3(0.12, 0.30, 0.32) * rim;\n" +
            "  fragColor = vec4(col, 1.0);\n" +
            "}\n";

    private static final String GROUND_VERTEX =
            "#version 300 es\n" +
            "precision mediump float;\n" +
            "uniform mat4 uMvp;\n" +
            "in vec3 aPos;\n" +
            "void main() { gl_Position = uMvp * vec4(aPos, 1.0); }\n";
    private static final String GROUND_FRAGMENT =
            "#version 300 es\n" +
            "precision mediump float;\n" +
            "out vec4 fragColor;\n" +
            "void main() { fragColor = vec4(0.085, 0.115, 0.125, 1.0); }\n";

    private final Context context;
    private final SoftTissueSettings settings;
    private final int memoryClassMb;
    private final TierGovernor governor = new TierGovernor();
    private final SkinBakeCache bakeCache = new SkinBakeCache(governor);
    private final SolvePipeline pipeline = new SolvePipeline();
    private final Object poseLock = new Object();

    private Skeleton skeleton;
    private Pose pose;
    private volatile String presetId;
    private volatile boolean meshDirty = true;
    private int bodyProgram = 0;
    private int groundProgram = 0;
    private int posLoc, normalLoc, jointLoc, weightLoc, mvpLoc, realLoc, dualLoc, camLoc, softLoc;
    private int indentCenterLoc, indentNormalLoc, indentDepthLoc, indentRadiusLoc;
    private int gMvpLoc, gPosLoc;
    private FloatBuffer posBuf, normBuf, jointBuf, weightBuf, groundBuf;
    private ShortBuffer indexBuf;
    private int indexCount;
    private int width = 1, height = 1;
    private float aspect = 1f;

    private float yaw = 0.35f, pitch = 0.08f;
    private float camRadius = 2.55f;
    private long lastFrameNs = 0L;
    private volatile long lastTouchMs = 0L;
    private volatile boolean touching = false;

    public BodyRenderer(Context context, SoftTissueSettings settings) {
        this.context = context;
        this.settings = settings;
        this.presetId = settings.presetId;
        this.memoryClassMb = resolveMemoryClass(context);
        this.skeleton = SkeletonGenerator.generate(presetId);
        this.pose = new Pose(skeleton);
    }

    private static int resolveMemoryClass(Context ctx) {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    ctx.getSystemService(Context.ACTIVITY_SERVICE);
            return am != null ? am.getMemoryClass() : 256;
        } catch (Throwable ignored) {
            return 256;
        }
    }

    public TierGovernor governor() { return governor; }
    public Skeleton skeleton() { return skeleton; }
    public Pose pose() { return pose; }
    public SkinBakeCache bakeCache() { return bakeCache; }

    public void setPreset(String id) {
        synchronized (poseLock) {
            if (id == null || id.equals(presetId)) return;
            presetId = id;
            skeleton = SkeletonGenerator.generate(id);
            pose = new Pose(skeleton);
            meshDirty = true;
        }
    }

    public void setTierHint(int w, int h) {
        width = Math.max(1, w);
        height = Math.max(1, h);
        aspect = (float) width / (float) height;
        float density = context.getResources().getDisplayMetrics().density;
        governor.configure((long) width * height, memoryClassMb, Math.max(1f, density));
        bakeCache.update(0.45f * skeleton.profile.tissueMaskScale, 0.35f);
    }

    public void toggleSettleMode() {
        synchronized (poseLock) {
            String next = TierGovernor.MODE_HERO_SETTLE.equals(settings.settleMode)
                    ? TierGovernor.MODE_SMOOTH_ORBIT : TierGovernor.MODE_HERO_SETTLE;
            settings.settleMode = next;
            governor.setMode(next);
        }
    }

    public void orbitBy(float dx, float dy) {
        yaw -= dx * 0.008f;
        pitch = Math.max(-0.45f, Math.min(0.55f, pitch + dy * 0.006f));
    }

    public boolean onTouchEvent(MotionEvent e) {
        long now = System.currentTimeMillis();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                lastTouchMs = now;
                lastX = e.getX(); lastY = e.getY();
                governor.beginDrag(now);
                return true;
            case MotionEvent.ACTION_MOVE:
                lastTouchMs = now;
                orbitBy(e.getX() - lastX, e.getY() - lastY);
                lastX = e.getX(); lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touching = false;
                lastTouchMs = now;
                governor.endDrag(now);
                return true;
            default:
                return true;
        }
    }
    private float lastX, lastY;

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        GLES20.glClearColor(0.055f, 0.075f, 0.090f, 1f);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glCullFace(GLES20.GL_BACK);
        GLES20.glFrontFace(GLES20.GL_CCW);
        bodyProgram = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER);
        groundProgram = buildProgram(GROUND_VERTEX, GROUND_FRAGMENT);
        posLoc = GLES20.glGetAttribLocation(bodyProgram, "aPos");
        normalLoc = GLES20.glGetAttribLocation(bodyProgram, "aNormal");
        jointLoc = GLES20.glGetAttribLocation(bodyProgram, "aJoints");
        weightLoc = GLES20.glGetAttribLocation(bodyProgram, "aWeights");
        mvpLoc = GLES20.glGetUniformLocation(bodyProgram, "uMvp");
        realLoc = GLES20.glGetUniformLocation(bodyProgram, "uReal");
        dualLoc = GLES20.glGetUniformLocation(bodyProgram, "uDual");
        camLoc = GLES20.glGetUniformLocation(bodyProgram, "uCam");
        softLoc = GLES20.glGetUniformLocation(bodyProgram, "uSoftness");
        indentCenterLoc = GLES20.glGetUniformLocation(bodyProgram, "uIndentCenter");
        indentNormalLoc = GLES20.glGetUniformLocation(bodyProgram, "uIndentNormal");
        indentDepthLoc = GLES20.glGetUniformLocation(bodyProgram, "uIndentDepth");
        indentRadiusLoc = GLES20.glGetUniformLocation(bodyProgram, "uIndentRadius");
        gMvpLoc = GLES20.glGetUniformLocation(groundProgram, "uMvp");
        gPosLoc = GLES20.glGetAttribLocation(groundProgram, "aPos");

        float[] ground = {-2.5f, -0.002f, -2.5f, 2.5f, -0.002f, -2.5f, 2.5f, -0.002f, 2.5f,
                -2.5f, -0.002f, -2.5f, 2.5f, -0.002f, 2.5f, -2.5f, -0.002f, 2.5f};
        groundBuf = toFloatBuffer(ground);
        governor.setMode(settings.settleMode);
        meshDirty = true;
    }

    private void uploadMeshIfNeeded() {
        if (!meshDirty) return;
        meshDirty = false;
        MeshData m = skeleton.mesh;
        posBuf = toFloatBuffer(m.positions);
        normBuf = toFloatBuffer(m.normals);
        jointBuf = toFloatBuffer(m.joints);
        weightBuf = toFloatBuffer(m.weights);
        indexBuf = toShortBuffer(m.indices);
        indexCount = m.indices.length;
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = Math.max(1, w);
        height = Math.max(1, h);
        aspect = (float) width / (float) height;
        GLES20.glViewport(0, 0, width, height);
        setTierHint(width, height);
    }

    @Override public void onDrawFrame(GL10 gl) {
        long nowNs = System.nanoTime();
        float dt = lastFrameNs == 0L ? 1f / 60f : Math.min(0.05f, (nowNs - lastFrameNs) / 1e9f);
        lastFrameNs = nowNs;
        long nowMs = System.currentTimeMillis();
        if (nowNs % 8 == 0) governor.addFrameTime(dt * 1000f);
        governor.tick(nowMs);
        // Restore after 200 ms even if an UP event was lost.
        if (!touching && nowMs - lastTouchMs > TierGovernor.SETTLE_IDLE_MS && governor.dragging()) {
            governor.endDrag(lastTouchMs);
        }

        boolean regenerate = false;
        synchronized (poseLock) {
            regenerate = meshDirty || !skeleton.profile.id.equals(presetId) || !pose.skeleton.profile.id.equals(settings.presetId);
            if (regenerate && !presetId.equals(settings.presetId)) {
                presetId = settings.presetId;
                skeleton = SkeletonGenerator.generate(presetId);
                pose = new Pose(skeleton);
            }
            pipeline.solve(pose, settings, dt);
        }
        uploadMeshIfNeeded();
        bakeCache.update(0.45f * skeleton.profile.tissueMaskScale, 0.35f);

        if (TierGovernor.MODE_SMOOTH_ORBIT.equals(settings.settleMode)) {
            if (!touching) yaw += dt * 0.22f;
        } else {
            if (!touching) {
                // Hero settle: ease toward a three-quarter hero angle.
                float target = 0.42f;
                float delta = wrap(target - yaw);
                yaw += delta * Math.min(1f, dt * 1.8f);
                pitch += (0.07f - pitch) * Math.min(1f, dt * 1.8f);
            }
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        float[] view = new float[16];
        float[] proj = new float[16];
        float[] mvp = new float[16];
        Vec3 target = new Vec3(0f, 0.92f, 0.04f);
        float cy = (float) Math.cos(pitch), sy = (float) Math.sin(pitch);
        Vec3 eye = new Vec3(
                target.x + camRadius * cy * (float) Math.sin(yaw),
                target.y + 0.25f + camRadius * sy,
                target.z + camRadius * cy * (float) Math.cos(yaw));
        android.opengl.Matrix.setLookAtM(view, 0, eye.x, eye.y, eye.z, target.x, target.y, target.z, 0f, 1f, 0f);
        android.opengl.Matrix.perspectiveM(proj, 0, 42f, aspect, 0.05f, 50f);
        android.opengl.Matrix.multiplyMM(mvp, 0, proj, 0, view, 0);

        drawGround(mvp);
        drawBody(mvp, eye);
    }

    private static float wrap(float a) {
        while (a > Math.PI) a -= (float) (2 * Math.PI);
        while (a < -Math.PI) a += (float) (2 * Math.PI);
        return a;
    }

    private void drawGround(float[] mvp) {
        GLES20.glUseProgram(groundProgram);
        GLES20.glUniformMatrix4fv(gMvpLoc, 1, false, mvp, 0);
        GLES20.glEnableVertexAttribArray(gPosLoc);
        GLES20.glVertexAttribPointer(gPosLoc, 3, GLES20.GL_FLOAT, false, 0, groundBuf);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 6);
        GLES20.glDisableVertexAttribArray(gPosLoc);
    }

    private void drawBody(float[] mvp, Vec3 eye) {
        if (indexCount == 0) return;
        DualQuaternionSkinner.Palette pal = pipeline.lastPalette();
        if (pal == null) return;
        GLES20.glUseProgram(bodyProgram);
        GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvp, 0);
        int bones = Math.min(MAX_BONES, skeleton.boneCount());
        float[] real = new float[MAX_BONES * 4];
        float[] dual = new float[MAX_BONES * 4];
        System.arraycopy(pal.real, 0, real, 0, bones * 4);
        System.arraycopy(pal.dual, 0, dual, 0, bones * 4);
        // Keep the reference bone normalised even if unused slots are zero.
        for (int b = bones; b < MAX_BONES; b++) real[b * 4] = 1f;
        GLES20.glUniform4fv(realLoc, MAX_BONES, real, 0);
        GLES20.glUniform4fv(dualLoc, MAX_BONES, dual, 0);
        GLES20.glUniform3f(camLoc, eye.x, eye.y, eye.z);
        GLES20.glUniform1f(softLoc, settings.softTissue ? settings.softnessPercent / 100f : 0f);
        GLES20.glUniform3f(indentCenterLoc, pose.lastContactPoint.x, pose.lastContactPoint.y, pose.lastContactPoint.z);
        GLES20.glUniform3f(indentNormalLoc, -pose.lastContactNormal.x, -pose.lastContactNormal.y, -pose.lastContactNormal.z);
        GLES20.glUniform1f(indentDepthLoc, settings.softTissue ? pose.lastIndentDepth : 0f);
        GLES20.glUniform1f(indentRadiusLoc, 0.085f);

        bindAttr(posLoc, 3, posBuf);
        bindAttr(normalLoc, 3, normBuf);
        bindAttr(jointLoc, 4, jointBuf);
        bindAttr(weightLoc, 4, weightBuf);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, indexBuf);
        GLES20.glDisableVertexAttribArray(posLoc);
        GLES20.glDisableVertexAttribArray(normalLoc);
        GLES20.glDisableVertexAttribArray(jointLoc);
        GLES20.glDisableVertexAttribArray(weightLoc);
    }

    private static void bindAttr(int loc, int size, FloatBuffer buf) {
        if (loc < 0) return;
        buf.position(0);
        GLES20.glEnableVertexAttribArray(loc);
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, 0, buf);
    }

    private static FloatBuffer toFloatBuffer(float[] data) {
        FloatBuffer b = ByteBuffer.allocateDirect(data.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(data).position(0);
        return b;
    }

    private static ShortBuffer toShortBuffer(short[] data) {
        ShortBuffer b = ByteBuffer.allocateDirect(data.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
        b.put(data).position(0);
        return b;
    }

    private static int buildProgram(String vs, String fs) {
        int v = compile(GLES20.GL_VERTEX_SHADER, vs);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, v);
        GLES20.glAttachShader(p, f);
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(p);
            GLES20.glDeleteProgram(p);
            throw new RuntimeException("Shader link failed: " + log);
        }
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
        return p;
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(s);
            GLES20.glDeleteShader(s);
            throw new RuntimeException("Shader compile failed: " + log);
        }
        return s;
    }
}
