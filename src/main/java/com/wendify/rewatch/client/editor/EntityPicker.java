package com.wendify.rewatch.client.editor;

import com.wendify.rewatch.client.ui.Icons;
import com.wendify.rewatch.client.ui.Segmented;
import com.wendify.rewatch.client.ui.Theme;
import com.wendify.rewatch.compat.Ships;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The list of entities near the camera to attach a keyframe to: the one under the crosshair first, then the nearest,
 * with filters for players, mobs, vehicles and projectiles. Flying ships are listed among the vehicles. Hovering a row outlines the entity in the world.
 */
final class EntityPicker {
    static final int W = 216;
    private static final int ROW_H = 14, VISIBLE = 9, MAX = 30, RANGE = 128, SHIP_RANGE = 512;
    private static final int HEADER = 18, FILTERS = 16, FOOTER = 14;
    private static final int ALL = 0, PLAYERS = 1, MOBS = 2, VEHICLES = 3, SHOTS = 4;
    private static final int[] COLORS = {Theme.TEXT_FAINT, 0xFF5AA9FF, 0xFF6BD08A, 0xFFFFB054, 0xFFFF6B6B};

    /** One line of the list: an entity, or a flying ship. */
    record Row(@Nullable Entity entity, @Nullable Ships.Ship ship, double distance) {
        UUID id() {
            return entity != null ? entity.getUUID() : ship.id();
        }

        String name() {
            return entity != null ? entity.getName().getString() : shipName(ship);
        }

        String type() {
            if (entity != null) {
                return entity.getType().getDescription().getString();
            }
            return Math.round(ship.size().x) + "×" + Math.round(ship.size().y) + "×" + Math.round(ship.size().z);
        }

        int category() {
            return entity != null ? EntityPicker.category(entity) : VEHICLES;
        }
    }

    static String shipName(Ships.Ship ship) {
        return ship.name().isBlank() ? Component.translatable("rewatch.attach.ship").getString() : ship.name();
    }

    /** The filter last used, kept between openings. */
    private static int filter = ALL;

    final int keyframeId;
    private final int x, y;
    private final Segmented filters;
    private final Consumer<Entity> onPick;
    @Nullable
    private final Consumer<Ships.Ship> onShip;
    private List<Row> rows = List.of();
    @Nullable
    private Entity aimed;
    private boolean waiting;
    private int scroll;

    /** @param onShip what to do with a chosen ship, or null to list only entities */
    EntityPicker(int keyframeId, int x, int y, int screenH, Consumer<Entity> onPick, @Nullable Consumer<Ships.Ship> onShip) {
        this.keyframeId = keyframeId;
        this.x = x;
        this.y = Math.max(28, Math.min(y, screenH - height() - 4));
        this.onPick = onPick;
        this.onShip = onShip;
        this.filters = new Segmented(this.x + 4, this.y + HEADER, W - 8, 14, List.of(
                Component.translatable("rewatch.attach.filter.all"), Component.translatable("rewatch.attach.filter.players"),
                Component.translatable("rewatch.attach.filter.mobs"), Component.translatable("rewatch.attach.filter.vehicles"),
                Component.translatable("rewatch.attach.filter.shots")), filter, i -> {
            filter = i;
            scroll = 0;
            refresh(aimed, waiting);
        });
    }

    static int height() {
        return HEADER + FILTERS + VISIBLE * ROW_H + 4 + FOOTER;
    }

    private static int category(Entity e) {
        if (e instanceof Player) {
            return PLAYERS;
        }
        if (e instanceof LivingEntity) {
            return MOBS;
        }
        if (e instanceof VehicleEntity) {
            return VEHICLES;
        }
        if (e instanceof Projectile) {
            return SHOTS;
        }
        return ALL;
    }

    private static Vec3 eye() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    /** Lists the entities around the camera again (they move); {@code waiting} while the replay seeks. */
    void refresh(@Nullable Entity aimed, boolean waiting) {
        this.aimed = aimed;
        this.waiting = waiting;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || waiting) {
            rows = List.of();
            return;
        }
        Vec3 eye = eye();
        List<Row> list = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || e == mc.getCameraEntity() || e.isRemoved() || e instanceof ExperienceOrb
                    || e.distanceToSqr(eye) > RANGE * RANGE || (filter != ALL && category(e) != filter)) {
                continue;
            }
            list.add(new Row(e, null, Math.sqrt(e.distanceToSqr(eye))));
        }
        if (onShip != null && (filter == ALL || filter == VEHICLES)) {
            for (Ships.Ship ship : Ships.all(mc.level, 1F)) {
                double distance = ship.distanceTo(eye);
                if (distance <= SHIP_RANGE) {
                    list.add(new Row(null, ship, distance));
                }
            }
        }
        // A ship is often made of several: of those that are equally near, the largest is the one meant.
        list.sort(Comparator.<Row>comparingDouble(r -> r.entity != null && r.entity == aimed ? -1 : r.distance)
                .thenComparingDouble(r -> r.ship == null ? 0 : -r.ship.volume()));
        rows = list.size() > MAX ? List.copyOf(list.subList(0, MAX)) : list;
        scroll = Math.max(0, Math.min(scroll, rows.size() - VISIBLE));
    }

    boolean isOver(double mx, double my) {
        return mx >= x && mx < x + W && my >= y && my < y + height();
    }

    private int listTop() {
        return y + HEADER + FILTERS;
    }

    @Nullable
    Row hovered(double mx, double my) {
        if (mx < x + 2 || mx >= x + W - 2 || my < listTop()) {
            return null;
        }
        int i = (int) ((my - listTop()) / ROW_H);
        if (i >= VISIBLE || scroll + i >= rows.size()) {
            return null;
        }
        return rows.get(scroll + i);
    }

    /** Handles a click; returns whether it was on the list. */
    boolean click(double mx, double my) {
        if (!isOver(mx, my)) {
            return false;
        }
        if (filters.isMouseOver(mx, my)) {
            filters.mouseClicked(mx, my, 0);
            return true;
        }
        Row row = hovered(mx, my);
        if (row != null && row.entity != null) {
            onPick.accept(row.entity);
        } else if (row != null && onShip != null) {
            onShip.accept(row.ship);
        }
        return true;
    }

    void scroll(double amount) {
        scroll = Math.max(0, Math.min(rows.size() - VISIBLE, scroll - (int) Math.signum(amount)));
    }

    void render(GuiGraphics g, int mx, int my) {
        Font font = Minecraft.getInstance().font;
        int h = height();
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        Theme.roundedBox(g, x, y, W, h, Theme.MENU, Theme.PANEL_BORDER);
        Icons.draw(g, "attach", x + 5, y + 3, 12, Theme.MARKER);
        g.drawString(font, Component.translatable(keyframeId == EditorScreen.ANIMATE_PICK ? "rewatch.animate.title"
                : keyframeId == EditorScreen.SKIN_PICK ? "rewatch.puppet.skin.pick_title"
                : keyframeId == EditorScreen.VOICE_PICK ? "rewatch.voice.pick_title" : "rewatch.attach.title"), x + 20, y + 6, Theme.TEXT, false);
        filters.render(g, mx, my, 0);

        int top = listTop();
        if (waiting || rows.isEmpty()) {
            Component msg = Component.translatable(waiting ? "rewatch.attach.waiting" : "rewatch.attach.none");
            g.drawCenteredString(font, msg, x + W / 2, top + (VISIBLE * ROW_H) / 2 - 4, Theme.TEXT_FAINT);
        }
        Row hover = hovered(mx, my);
        boolean bar = rows.size() > VISIBLE;
        int right = x + W - (bar ? 8 : 4);
        for (int i = 0; i < VISIBLE && scroll + i < rows.size(); i++) {
            Row e = rows.get(scroll + i);
            int ry = top + i * ROW_H;
            if (e == hover) {
                Theme.rounded(g, x + 2, ry, right - x - 2, ROW_H, Theme.BUTTON_HOVER);
            }
            if (e.entity != null && e.entity == aimed) {
                Icons.draw(g, "target", x + 4, ry + 1, 12, Theme.ACCENT_WARM);
            } else {
                Theme.rounded(g, x + 8, ry + 5, 4, 4, COLORS[e.category()]);
            }
            String dist = Math.round(e.distance) + " m";
            int distX = right - 2 - font.width(dist);
            g.drawString(font, dist, distX, ry + 3, Theme.TEXT_FAINT, false);
            String name = e.name();
            String type = e.type();
            int textX = x + 18, room = distX - 6 - textX;
            String shown = font.plainSubstrByWidth(name, room);
            g.drawString(font, shown, textX, ry + 3, e == hover ? Theme.TEXT : Theme.TEXT_DIM, false);
            int used = font.width(shown);
            if (!type.equals(name) && shown.equals(name) && used + 6 + font.width(type) <= room) {
                g.drawString(font, type, textX + used + 6, ry + 3, Theme.TEXT_FAINT, false);
            }
        }
        if (bar) {
            int trackH = VISIBLE * ROW_H;
            int thumbH = Math.max(8, trackH * VISIBLE / rows.size());
            int thumbY = top + (trackH - thumbH) * scroll / Math.max(1, rows.size() - VISIBLE);
            g.fill(x + W - 5, top, x + W - 3, top + trackH, Theme.GROUP);
            g.fill(x + W - 5, thumbY, x + W - 3, thumbY + thumbH, Theme.TEXT_FAINT);
        }
        g.fill(x + 4, y + h - FOOTER - 1, x + W - 4, y + h - FOOTER, Theme.PANEL_BORDER);
        g.drawString(font, font.plainSubstrByWidth(Component.translatable("rewatch.attach.hint").getString(), W - 12),
                x + 6, y + h - FOOTER + 3, Theme.TEXT_FAINT, false);
        g.pose().popPose();
    }
}
