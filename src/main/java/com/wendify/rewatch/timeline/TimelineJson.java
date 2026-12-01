package com.wendify.rewatch.timeline;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads and writes timelines as JSON ({@code <recording>.timeline.json}). A file holds a list of timelines and which
 * one is active, so several cuts of one recording can live side by side.
 */
public final class TimelineJson {
    public static final int FORMAT = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private TimelineJson() {
    }

    /** All timelines of a recording plus the index of the one being edited. */
    public record Project(List<Timeline> timelines, int active) {
        public Timeline current() {
            return timelines.get(Math.max(0, Math.min(timelines.size() - 1, active)));
        }
    }

    public static String write(Project project) {
        JsonObject root = new JsonObject();
        root.addProperty("format", FORMAT);
        root.addProperty("active", project.active());
        JsonArray list = new JsonArray();
        for (Timeline t : project.timelines()) {
            list.add(toJson(t));
        }
        root.add("timelines", list);
        return GSON.toJson(root);
    }

    public static Project read(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        List<Timeline> timelines = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray("timelines")) {
            timelines.add(fromJson(e.getAsJsonObject()));
        }
        if (timelines.isEmpty()) {
            timelines.add(new Timeline());
        }
        int active = root.has("active") ? root.get("active").getAsInt() : 0;
        return new Project(timelines, active);
    }

    public static String writeOne(Timeline t) {
        return GSON.toJson(toJson(t));
    }

    public static Timeline readOne(String json) {
        return fromJson(JsonParser.parseString(json).getAsJsonObject());
    }

    public static JsonObject toJson(Timeline t) {
        JsonObject o = new JsonObject();
        o.addProperty("name", t.name);
        if (t.inMs != null) {
            o.addProperty("in", t.inMs);
        }
        if (t.dayTime != null) {
            o.addProperty("dayTime", t.dayTime);
        }
        if (t.weather != null) {
            o.addProperty("weather", t.weather);
        }
        if (t.outMs != null) {
            o.addProperty("out", t.outMs);
        }
        JsonArray keys = new JsonArray();
        for (Keyframe k : t.keyframes()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", k.id);
            j.addProperty("t", k.timeMs);
            CameraPose p = k.pose;
            JsonArray pos = new JsonArray();
            pos.add(p.x());
            pos.add(p.y());
            pos.add(p.z());
            j.add("pos", pos);
            j.addProperty("yaw", p.yaw());
            j.addProperty("pitch", p.pitch());
            j.addProperty("roll", p.roll());
            j.addProperty("fov", p.fov());
            j.addProperty("easing", k.easing.id());
            if (k.easing == Easing.CUSTOM) {
                JsonArray c = new JsonArray();
                for (double d : k.curve) {
                    c.add(d);
                }
                j.add("curve", c);
            }
            j.addProperty("shape", k.shape.name().toLowerCase());
            if (k.constantSpeed) {
                j.addProperty("constantSpeed", true);
            }
            if (k.lookAt != null) {
                JsonObject l = new JsonObject();
                if (k.lookAt.entity() != null) {
                    l.addProperty("entity", k.lookAt.entity().toString());
                }
                l.addProperty("x", k.lookAt.x());
                l.addProperty("y", k.lookAt.y());
                l.addProperty("z", k.lookAt.z());
                j.add("lookAt", l);
            }
            if (k.follow != null) {
                j.addProperty("follow", k.follow.toString());
            }
            if (k.focus != null) {
                JsonObject f = new JsonObject();
                f.addProperty("mode", k.focus.mode().id());
                f.addProperty("distance", k.focus.distance());
                f.addProperty("fStop", k.focus.fStop());
                if (k.focus.target() != null) {
                    f.addProperty("target", k.focus.target().toString());
                }
                j.add("focus", f);
            }
            if (k.shake != null) {
                JsonObject s = new JsonObject();
                s.addProperty("style", k.shake.style().id());
                s.addProperty("amount", k.shake.amount());
                s.addProperty("move", k.shake.move());
                j.add("shake", s);
            }
            if (k.label != null) {
                j.addProperty("label", k.label);
            }
            keys.add(j);
        }
        o.add("keyframes", keys);
        JsonArray speed = new JsonArray();
        for (SpeedKey s : t.speedKeys()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", s.id());
            j.addProperty("t", s.timeMs());
            j.addProperty("speed", s.speed());
            j.addProperty("easing", s.easing().id());
            speed.add(j);
        }
        o.add("speed", speed);
        JsonArray markers = new JsonArray();
        for (Marker m : t.markers()) {
            JsonObject j = new JsonObject();
            j.addProperty("t", m.timeMs());
            j.addProperty("name", m.name());
            markers.add(j);
        }
        o.add("markers", markers);
        return o;
    }

    public static Timeline fromJson(JsonObject o) {
        Timeline t = new Timeline();
        if (o.has("name")) {
            t.name = o.get("name").getAsString();
        }
        if (o.has("in")) {
            t.inMs = o.get("in").getAsLong();
        }
        if (o.has("out")) {
            t.outMs = o.get("out").getAsLong();
        }
        if (o.has("dayTime")) {
            t.dayTime = Math.floorMod(o.get("dayTime").getAsInt(), 24000);
        }
        if (o.has("weather")) {
            t.weather = o.get("weather").getAsString();
        }
        if (o.has("keyframes")) {
            for (JsonElement e : o.getAsJsonArray("keyframes")) {
                JsonObject j = e.getAsJsonObject();
                JsonArray pos = j.getAsJsonArray("pos");
                CameraPose pose = new CameraPose(pos.get(0).getAsDouble(), pos.get(1).getAsDouble(), pos.get(2).getAsDouble(),
                        j.get("yaw").getAsFloat(), j.get("pitch").getAsFloat(),
                        j.has("roll") ? j.get("roll").getAsFloat() : 0,
                        j.has("fov") ? j.get("fov").getAsFloat() : CameraPose.DEFAULT_FOV);
                Keyframe k = new Keyframe(j.get("id").getAsInt(), j.get("t").getAsLong(), pose);
                k.easing = Easing.byId(j.has("easing") ? j.get("easing").getAsString() : "smooth");
                if (j.has("curve")) {
                    JsonArray c = j.getAsJsonArray("curve");
                    for (int i = 0; i < 4 && i < c.size(); i++) {
                        k.curve[i] = c.get(i).getAsDouble();
                    }
                }
                if (j.has("shape") && j.get("shape").getAsString().equals("linear")) {
                    k.shape = Keyframe.PathShape.LINEAR;
                }
                k.constantSpeed = j.has("constantSpeed") && j.get("constantSpeed").getAsBoolean();
                if (j.has("lookAt")) {
                    JsonObject l = j.getAsJsonObject("lookAt");
                    UUID entity = l.has("entity") ? UUID.fromString(l.get("entity").getAsString()) : null;
                    k.lookAt = new Keyframe.Target(entity, l.get("x").getAsDouble(), l.get("y").getAsDouble(), l.get("z").getAsDouble());
                }
                if (j.has("follow")) {
                    k.follow = UUID.fromString(j.get("follow").getAsString());
                }
                if (j.has("focus")) {
                    JsonObject f = j.getAsJsonObject("focus");
                    k.focus = new Focus(Focus.Mode.byId(f.has("mode") ? f.get("mode").getAsString() : "manual"),
                            f.has("distance") ? f.get("distance").getAsDouble() : Focus.DEFAULT_DISTANCE,
                            f.has("fStop") ? f.get("fStop").getAsFloat() : Focus.DEFAULT_F_STOP,
                            f.has("target") ? UUID.fromString(f.get("target").getAsString()) : null);
                }
                if (j.has("shake")) {
                    JsonObject s = j.getAsJsonObject("shake");
                    k.shake = new Shake(Shake.Style.byId(s.has("style") ? s.get("style").getAsString() : "handheld"),
                            s.has("amount") ? s.get("amount").getAsDouble() : Shake.DEFAULT_AMOUNT,
                            s.has("move") && s.get("move").getAsBoolean());
                }
                if (j.has("label")) {
                    k.label = j.get("label").getAsString();
                }
                t.addKeyframe(k);
            }
        }
        if (o.has("speed")) {
            for (JsonElement e : o.getAsJsonArray("speed")) {
                JsonObject j = e.getAsJsonObject();
                t.replaceSpeedKey(new SpeedKey(j.get("id").getAsInt(), j.get("t").getAsLong(), j.get("speed").getAsDouble(),
                        Easing.byId(j.get("easing").getAsString())));
            }
        }
        if (o.has("markers")) {
            for (JsonElement e : o.getAsJsonArray("markers")) {
                JsonObject j = e.getAsJsonObject();
                t.addMarker(new Marker(j.get("t").getAsLong(), j.get("name").getAsString()));
            }
        }
        return t;
    }
}
