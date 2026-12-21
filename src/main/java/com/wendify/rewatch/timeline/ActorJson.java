package com.wendify.rewatch.timeline;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** The "actors" array of a timeline in the JSON file (format 2). Absent in 0.1 files, which load unchanged. */
final class ActorJson {
    private ActorJson() {
    }

    static JsonArray write(Timeline t) {
        JsonArray list = new JsonArray();
        for (Actor a : t.actors()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", a.id);
            o.addProperty("entity", a.entity.toString());
            o.addProperty("kind", a.kind.id());
            o.addProperty("name", a.name);
            if (!a.visible) {
                o.addProperty("visible", false);
            }
            JsonArray pose = new JsonArray();
            for (TrackKey<Pose> k : a.pose().keys()) {
                JsonObject j = TimelineJson.trackKey(k);
                if (k.value != null) {
                    j.add("pose", pose(k.value));
                }
                pose.add(j);
            }
            o.add("pose", pose);
            JsonArray hidden = new JsonArray();
            for (TrackKey<Boolean> k : a.hidden().keys()) {
                JsonObject j = TimelineJson.trackKey(k);
                j.addProperty("hidden", Boolean.TRUE.equals(k.value));
                hidden.add(j);
            }
            if (!hidden.isEmpty()) {
                o.add("hidden", hidden);
            }
            ActorExtras.write(a, o);
            list.add(o);
        }
        return list;
    }

    static void read(JsonArray list, Timeline t) {
        for (JsonElement e : list) {
            JsonObject o = e.getAsJsonObject();
            Actor a = t.loadActor(o.get("id").getAsInt(), UUID.fromString(o.get("entity").getAsString()),
                    Actor.Kind.byId(str(o, "kind", "recorded")), str(o, "name", "Actor"));
            a.visible = !o.has("visible") || o.get("visible").getAsBoolean();
            if (o.has("pose")) {
                for (JsonElement ke : o.getAsJsonArray("pose")) {
                    JsonObject j = ke.getAsJsonObject();
                    TrackKey<Pose> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(),
                            j.has("pose") ? readPose(j.getAsJsonObject("pose")) : null);
                    TimelineJson.readTrackKey(j, k);
                    a.pose().add(k);
                }
            }
            if (o.has("hidden")) {
                for (JsonElement ke : o.getAsJsonArray("hidden")) {
                    JsonObject j = ke.getAsJsonObject();
                    TrackKey<Boolean> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(),
                            j.has("hidden") && j.get("hidden").getAsBoolean());
                    TimelineJson.readTrackKey(j, k);
                    a.hidden().add(k);
                }
            }
            ActorExtras.read(a, o);
        }
    }

    static JsonObject pose(Pose p) {
        JsonObject o = new JsonObject();
        if (!p.root().isIdentity()) {
            Pose.Root r = p.root();
            JsonArray root = new JsonArray();
            for (double d : new double[] {r.pitch(), r.yaw(), r.roll(), r.x(), r.y(), r.z(), r.scale()}) {
                root.add(d);
            }
            o.add("root", root);
        }
        if (!p.bones().isEmpty()) {
            JsonObject bones = new JsonObject();
            for (Map.Entry<String, Pose.Bone> e : p.bones().entrySet()) {
                Pose.Bone b = e.getValue();
                JsonArray arr = new JsonArray();
                arr.add(b.x());
                arr.add(b.y());
                arr.add(b.z());
                JsonObject bo = new JsonObject();
                bo.add("rot", arr);
                if (b.mode() != Pose.Mode.OVERRIDE) {
                    bo.addProperty("mode", b.mode().id());
                }
                if (b.weight() != 1) {
                    bo.addProperty("weight", b.weight());
                }
                bones.add(e.getKey(), bo);
            }
            o.add("bones", bones);
        }
        if (p.pin() != null) {
            JsonArray pin = new JsonArray();
            pin.add(p.pin().x());
            pin.add(p.pin().y());
            pin.add(p.pin().z());
            pin.add(p.pin().yaw());
            o.add("pin", pin);
        }
        if (p.freeze()) {
            o.addProperty("freeze", true);
        }
        return o;
    }

    static Pose readPose(JsonObject o) {
        Pose.Root root = Pose.Root.IDENTITY;
        if (o.has("root")) {
            JsonArray r = o.getAsJsonArray("root");
            root = new Pose.Root(r.get(0).getAsDouble(), r.get(1).getAsDouble(), r.get(2).getAsDouble(),
                    r.get(3).getAsDouble(), r.get(4).getAsDouble(), r.get(5).getAsDouble(), r.get(6).getAsDouble());
        }
        Map<String, Pose.Bone> bones = new LinkedHashMap<>();
        if (o.has("bones")) {
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("bones").entrySet()) {
                JsonObject bo = e.getValue().getAsJsonObject();
                JsonArray rot = bo.getAsJsonArray("rot");
                bones.put(e.getKey(), new Pose.Bone(rot.get(0).getAsDouble(), rot.get(1).getAsDouble(),
                        rot.get(2).getAsDouble(), Pose.Mode.byId(str(bo, "mode", "override")),
                        bo.has("weight") ? bo.get("weight").getAsDouble() : 1));
            }
        }
        Pose.Pin pin = null;
        if (o.has("pin")) {
            JsonArray p = o.getAsJsonArray("pin");
            pin = new Pose.Pin(p.get(0).getAsDouble(), p.get(1).getAsDouble(), p.get(2).getAsDouble(), p.get(3).getAsFloat());
        }
        return new Pose(root, bones, pin, o.has("freeze") && o.get("freeze").getAsBoolean());
    }

    static String str(JsonObject o, String key, String fallback) {
        return o.has(key) ? o.get(key).getAsString() : fallback;
    }
}
