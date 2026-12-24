package com.wendify.rewatch.replay;

import com.wendify.rewatch.ReWatchConfig;
import com.wendify.rewatch.timeline.CameraPose;
import com.wendify.rewatch.timeline.Focus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The viewer's camera in a replay: the spectator "player" the replay logs in as. It flies freely (WASD, space,
 * shift; scroll changes speed), can tilt (roll) and zoom (field of view), can look through a recorded entity's eyes,
 * and can be driven pose by pose by a camera path.
 */
public final class ReplayCamera {
    private final ReplaySession session;
    private float roll;
    private float fov = CameraPose.DEFAULT_FOV;
    private boolean fovOverridden;
    /** The free camera's focus (null: everything sharp). A camera path brings its own. */
    @Nullable
    private Focus focus;
    /** When set, the pose for the frame being drawn (path preview and export), replacing free flight. */
    @Nullable
    private CameraPose forcedPose;
    @Nullable
    private Entity spectating;
    private float flySpeed = 1.0F;

    ReplayCamera(ReplaySession session) {
        this.session = session;
    }

    void onWorldReady() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gameMode != null) {
            mc.gameMode.setLocalMode(GameType.SPECTATOR);
        }
        LocalPlayer player = mc.player;
        if (player != null) {
            player.getAbilities().flying = true;
            player.getAbilities().mayfly = true;
            applyFlySpeed();
        }
    }

    void onRespawn() {
        spectating = null;
        Minecraft.getInstance().execute(this::onWorldReady);
    }

    void reset() {
        roll = 0;
        fov = CameraPose.DEFAULT_FOV;
        fovOverridden = false;
        focus = null;
        forcedPose = null;
        spectating = null;
    }

    public float roll() {
        return forcedPose != null ? forcedPose.roll() : roll;
    }

    public void setRoll(float roll) {
        this.roll = (float) com.wendify.rewatch.timeline.PathEvaluator.wrapDegrees(roll);
    }

    public void addRoll(float delta) {
        setRoll(roll + delta);
    }

    /** Field of view to render with, or NaN to use the player's setting. */
    public float fovOrNaN() {
        if (forcedPose != null) {
            return forcedPose.fov();
        }
        return fovOverridden ? fov : Float.NaN;
    }

    public float fov() {
        if (forcedPose != null) {
            return forcedPose.fov();
        }
        return fovOverridden ? fov : Minecraft.getInstance().options.fov().get();
    }

    public void setFov(float fov) {
        this.fov = Math.max(5, Math.min(150, fov));
        this.fovOverridden = true;
    }

    public void addFov(float delta) {
        setFov(fov() + delta);
    }

    /** Levels the camera, and resets zoom and focus. */
    public void resetRollAndFov() {
        roll = 0;
        fovOverridden = false;
        focus = null;
    }

    @Nullable
    public Focus focus() {
        return focus;
    }

    public void setFocus(@Nullable Focus focus) {
        this.focus = focus;
    }

    public float flySpeed() {
        return flySpeed;
    }

    public void changeFlySpeed(float factor) {
        flySpeed = Math.max(0.05F, Math.min(20F, flySpeed * factor));
        applyFlySpeed();
    }

    void applyFlySpeed() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player != null) {
            float base = (float) (0.05 * ReWatchConfig.CAMERA_SPEED.get());
            // Fast playback runs more ticks a second, and the camera flies a step in each: shorter steps keep its speed.
            float faster = mc.level != null && mc.level.tickRateManager().runsNormally() ? (float) Math.max(1, session.speed()) : 1;
            player.getAbilities().setFlyingSpeed(base * flySpeed / faster);
        }
    }

    /** The camera's current pose, for adding a keyframe. */
    public CameraPose currentPose() {
        Minecraft mc = Minecraft.getInstance();
        Entity view = mc.getCameraEntity() != null ? mc.getCameraEntity() : mc.player;
        if (view == null) {
            return new CameraPose(0, 0, 0, 0, 0, roll(), fov());
        }
        Vec3 eye = view.getEyePosition();
        return new CameraPose(eye.x, eye.y, eye.z, view.getYRot(), view.getXRot(), roll(), fov());
    }

    // ------------------------------------------------------------------ spectating recorded entities

    @Nullable
    public Entity spectating() {
        return spectating;
    }

    /** Looks through this entity's eyes (null returns to the free camera). */
    public void spectate(@Nullable Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        spectating = entity;
        mc.setCameraEntity(entity == null ? mc.player : entity);
    }

    /** Keeps the spectated entity valid (it can despawn or be re-created on respawn). */
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (spectating != null && (spectating.isRemoved() || mc.level == null || spectating.level() != mc.level)) {
            spectate(null);
        }
        LocalPlayer player = mc.player;
        if (player != null && !player.getAbilities().flying) {
            player.getAbilities().flying = true;
        }
    }

    // ------------------------------------------------------------------ driven by a path

    @Nullable
    public CameraPose forcedPose() {
        return forcedPose;
    }

    /**
     * Places the camera exactly at a pose for the frame about to be drawn. Both the current and the previous position
     * are set, so the game's own interpolation between ticks cannot move it.
     */
    public void force(@Nullable CameraPose pose) {
        forcedPose = pose;
        if (pose == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            return;
        }
        if (spectating != null) {
            spectate(null);
        }
        double eye = player.getEyeHeight();
        double x = pose.x(), y = pose.y() - eye, z = pose.z();
        player.setPos(x, y, z);
        player.xo = player.xOld = x;
        player.yo = player.yOld = y;
        player.zo = player.zOld = z;
        player.setDeltaMovement(Vec3.ZERO);
        player.setYRot(pose.yaw());
        player.setXRot(pose.pitch());
        player.yRotO = pose.yaw();
        player.xRotO = pose.pitch();
        player.setYHeadRot(pose.yaw());
        player.yHeadRotO = pose.yaw();
        player.yBodyRot = pose.yaw();
        player.yBodyRotO = pose.yaw();
    }

    public void release() {
        forcedPose = null;
    }

    public ReplaySession session() {
        return session;
    }
}
