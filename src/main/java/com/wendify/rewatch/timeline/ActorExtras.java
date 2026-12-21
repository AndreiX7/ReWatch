package com.wendify.rewatch.timeline;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;

/** The puppet spec and Move lane of an actor in the JSON file (later lanes join here). */
final class ActorExtras {
    private ActorExtras() {
    }

    static void write(Actor a, JsonObject o) {
        if (!a.look().isEmpty()) {
            JsonArray look = new JsonArray();
            for (TrackKey<Look> k : a.look().keys()) {
                JsonObject j = TimelineJson.trackKey(k);
                if (k.value != null) {
                    JsonObject l = new JsonObject();
                    l.addProperty("target", k.value.target().id());
                    if (k.value.target() == Look.Target.ACTOR) {
                        l.addProperty("actor", k.value.actorId());
                    }
                    if (k.value.weight() != 1) {
                        l.addProperty("weight", k.value.weight());
                    }
                    j.add("look", l);
                }
                look.add(j);
            }
            o.add("look", look);
        }
        if (!a.mouth().isEmpty()) {
            JsonArray mouth = new JsonArray();
            for (TrackKey<MouthShape> k : a.mouth().keys()) {
                JsonObject j = TimelineJson.trackKey(k);
                if (k.value != null) {
                    j.addProperty("shape", k.value.name().toLowerCase(java.util.Locale.ROOT));
                }
                mouth.add(j);
            }
            o.add("mouth", mouth);
        }
        if (a.mouthStyle != MouthStyle.FINE) {
            o.addProperty("mouthStyle", a.mouthStyle.id());
        }
        if (a.puppet != null) {
            o.add("puppet", puppet(a.puppet));
        }
        if (!a.move().isEmpty()) {
            JsonArray move = new JsonArray();
            for (TrackKey<Xform> k : a.move().keys()) {
                JsonObject j = TimelineJson.trackKey(k);
                if (k.value != null) {
                    Xform x = k.value;
                    JsonArray v = new JsonArray();
                    v.add(x.x());
                    v.add(x.y());
                    v.add(x.z());
                    v.add(x.yaw());
                    v.add(x.headYaw());
                    v.add(x.pitch());
                    j.add("at", v);
                }
                move.add(j);
            }
            o.add("move", move);
        }
    }

    static void read(Actor a, JsonObject o) {
        if (o.has("look")) {
            for (JsonElement e : o.getAsJsonArray("look")) {
                JsonObject j = e.getAsJsonObject();
                Look l = null;
                if (j.has("look")) {
                    JsonObject lo = j.getAsJsonObject("look");
                    l = new Look(Look.Target.byId(ActorJson.str(lo, "target", "camera")), lo.has("actor") ? lo.get("actor").getAsInt() : -1,
                            lo.has("weight") ? lo.get("weight").getAsDouble() : 1);
                }
                TrackKey<Look> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(), l);
                TimelineJson.readTrackKey(j, k);
                a.look().add(k);
            }
        }
        if (o.has("mouth")) {
            for (JsonElement e : o.getAsJsonArray("mouth")) {
                JsonObject j = e.getAsJsonObject();
                MouthShape shape = null;
                if (j.has("shape")) {
                    try {
                        shape = MouthShape.valueOf(j.get("shape").getAsString().toUpperCase(java.util.Locale.ROOT));
                    } catch (IllegalArgumentException ignored) {
                        shape = MouthShape.CLOSED;
                    }
                }
                TrackKey<MouthShape> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(), shape);
                TimelineJson.readTrackKey(j, k);
                a.mouth().add(k);
            }
        }
        if (o.has("mouthStyle")) {
            a.mouthStyle = MouthStyle.byId(o.get("mouthStyle").getAsString());
        }
        if (o.has("puppet")) {
            a.puppet = readPuppet(o.getAsJsonObject("puppet"));
        }
        if (o.has("move")) {
            for (JsonElement e : o.getAsJsonArray("move")) {
                JsonObject j = e.getAsJsonObject();
                Xform x = null;
                if (j.has("at")) {
                    JsonArray v = j.getAsJsonArray("at");
                    x = new Xform(v.get(0).getAsDouble(), v.get(1).getAsDouble(), v.get(2).getAsDouble(),
                            v.get(3).getAsFloat(), v.size() > 4 ? v.get(4).getAsFloat() : v.get(3).getAsFloat(),
                            v.size() > 5 ? v.get(5).getAsFloat() : 0);
                }
                TrackKey<Xform> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(), x);
                TimelineJson.readTrackKey(j, k);
                a.move().add(k);
            }
        }
    }

    static JsonObject puppet(PuppetSpec p) {
        JsonObject o = new JsonObject();
        o.addProperty("type", p.type());
        o.addProperty("dimension", p.dimension());
        if (p.skin() != null) {
            PuppetSpec.Skin s = p.skin();
            JsonObject j = new JsonObject();
            put(j, "file", s.file());
            put(j, "profile", s.profileId());
            put(j, "textures", s.textures());
            put(j, "signature", s.signature());
            put(j, "name", s.name());
            if (s.slim()) {
                j.addProperty("slim", true);
            }
            o.add("skin", j);
        }
        put(o, "appearance", p.appearance());
        if (!p.gear().isEmpty()) {
            JsonObject g = new JsonObject();
            p.gear().forEach(g::addProperty);
            o.add("gear", g);
        }
        if (p.showName()) {
            o.addProperty("showName", true);
        }
        if (p.baby()) {
            o.addProperty("baby", true);
        }
        // walkFromPath stays for older readers (false: slides); gait says which cycle.
        if (!p.walkFromPath()) {
            o.addProperty("walkFromPath", false);
        } else if (p.gait() != PuppetSpec.Gait.AUTO) {
            o.addProperty("gait", p.gait().id());
        }
        return o;
    }

    static PuppetSpec readPuppet(JsonObject o) {
        PuppetSpec.Skin skin = null;
        if (o.has("skin")) {
            JsonObject j = o.getAsJsonObject("skin");
            skin = new PuppetSpec.Skin(opt(j, "file"), opt(j, "profile"), opt(j, "textures"), opt(j, "signature"),
                    opt(j, "name"), j.has("slim") && j.get("slim").getAsBoolean());
        }
        Map<String, String> gear = new LinkedHashMap<>();
        if (o.has("gear")) {
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("gear").entrySet()) {
                gear.put(e.getKey(), e.getValue().getAsString());
            }
        }
        return new PuppetSpec(ActorJson.str(o, "type", PuppetSpec.PLAYER), ActorJson.str(o, "dimension", "minecraft:overworld"),
                skin, opt(o, "appearance"), gear, o.has("showName") && o.get("showName").getAsBoolean(),
                o.has("baby") && o.get("baby").getAsBoolean(), readGait(o));
    }

    /** The gait: walkFromPath false is NONE (old files and new); else the saved gait, AUTO when there is none. */
    static PuppetSpec.Gait readGait(JsonObject o) {
        if (o.has("walkFromPath") && !o.get("walkFromPath").getAsBoolean()) {
            return PuppetSpec.Gait.NONE;
        }
        return PuppetSpec.Gait.byId(opt(o, "gait"));
    }

    private static void put(JsonObject o, String key, String value) {
        if (value != null) {
            o.addProperty(key, value);
        }
    }

    private static String opt(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }
}
