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
    /** Written when a timeline has actors (0.2); 0.1 files stay format 1. */
    public static final int FORMAT_ACTORS = 2;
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
        boolean actors = project.timelines().stream().anyMatch(t -> !t.actors().isEmpty() || !t.voices().isEmpty());
        root.addProperty("format", actors ? FORMAT_ACTORS : FORMAT);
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
            if (k.keepSubject) {
                j.addProperty("keepSubject", true);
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
            if (k.attach != null) {
                JsonObject a = new JsonObject();
                a.addProperty("entity", k.attach.entity().toString());
                a.addProperty("name", k.attach.name());
                a.addProperty("turn", k.attach.turn());
                a.addProperty("smoothing", k.attach.smoothing());
                if (k.attach.fallback() != null) {
                    JsonArray f = new JsonArray();
                    for (double d : k.attach.fallback()) {
                        f.add(d);
                    }
                    a.add("fallback", f);
                }
                j.add("attach", a);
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
        if (!t.lens().isEmpty()) {
            JsonArray lens = new JsonArray();
            for (TrackKey<Focus> k : t.lens().keys()) {
                JsonObject j = trackKey(k);
                if (k.value != null) {
                    j.add("focus", focusJson(k.value));
                }
                lens.add(j);
            }
            o.add("lens", lens);
        }
        if (!t.shake().isEmpty()) {
            JsonArray shake = new JsonArray();
            for (TrackKey<Shake> k : t.shake().keys()) {
                JsonObject j = trackKey(k);
                if (k.value != null) {
                    j.add("shake", shakeJson(k.value));
                }
                shake.add(j);
            }
            o.add("shake", shake);
        }
        if (!t.grade().isEmpty()) {
            JsonArray grade = new JsonArray();
            for (TrackKey<Grade> k : t.grade().keys()) {
                JsonObject j = trackKey(k);
                if (k.value != null) {
                    j.add("grade", gradeJson(k.value));
                }
                grade.add(j);
            }
            o.add("grade", grade);
        }
        JsonArray markers = new JsonArray();
        for (Marker m : t.markers()) {
            JsonObject j = new JsonObject();
            j.addProperty("t", m.timeMs());
            j.addProperty("name", m.name());
            markers.add(j);
        }
        o.add("markers", markers);
        if (!t.actors().isEmpty()) {
            o.add("actors", ActorJson.write(t));
        }
        if (!t.voices().isEmpty()) {
            JsonArray voices = new JsonArray();
            for (VoiceLine v : t.voices()) {
                JsonObject j = new JsonObject();
                j.addProperty("id", v.id);
                j.addProperty("file", v.file);
                j.addProperty("name", v.name);
                j.addProperty("t", v.startMs);
                j.addProperty("length", v.lengthMs);
                if (v.trimStartMs != 0) {
                    j.addProperty("trim", v.trimStartMs);
                }
                if (v.actorId >= 0) {
                    j.addProperty("actor", v.actorId);
                }
                if (v.gain != 1) {
                    j.addProperty("gain", v.gain);
                }
                if (v.positional) {
                    j.addProperty("positional", true);
                }
                JsonObject lip = new JsonObject();
                lip.addProperty("sensitivity", v.lipSensitivity);
                lip.addProperty("open", v.lipOpen);
                lip.addProperty("round", v.lipRound);
                lip.addProperty("hold", v.lipHoldMs);
                lip.addProperty("filter", v.voiceFilter);
                lip.addProperty("synced", v.lipSynced);
                j.add("lipSync", lip);
                voices.add(j);
            }
            o.add("voices", voices);
        }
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
        List<Object[]> oldEffects = new ArrayList<>();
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
                k.keepSubject = j.has("keepSubject") && j.get("keepSubject").getAsBoolean();
                if (j.has("lookAt")) {
                    JsonObject l = j.getAsJsonObject("lookAt");
                    UUID entity = l.has("entity") ? UUID.fromString(l.get("entity").getAsString()) : null;
                    k.lookAt = new Keyframe.Target(entity, l.get("x").getAsDouble(), l.get("y").getAsDouble(), l.get("z").getAsDouble());
                }
                if (j.has("attach")) {
                    JsonObject a = j.getAsJsonObject("attach");
                    double[] fallback = null;
                    if (a.has("fallback")) {
                        JsonArray f = a.getAsJsonArray("fallback");
                        if (f.size() == 5 || f.size() == 6) {
                            fallback = new double[f.size()];
                            for (int i = 0; i < fallback.length; i++) {
                                fallback[i] = f.get(i).getAsDouble();
                            }
                        }
                    }
                    k.attach = new Attach(UUID.fromString(a.get("entity").getAsString()),
                            a.has("name") ? a.get("name").getAsString() : "", a.has("turn") && a.get("turn").getAsBoolean(),
                            a.has("smoothing") ? a.get("smoothing").getAsDouble() : 0, fallback);
                } else if (j.has("follow")) {
                    // Older timelines: follow kept the position offset and the camera's own direction.
                    k.attach = new Attach(UUID.fromString(j.get("follow").getAsString()), "", false, 0, null);
                }
                // Older timelines kept focus and shake on camera keyframes; they become keys on their own tracks.
                if (j.has("focus") || j.has("shake")) {
                    oldEffects.add(new Object[] {k, j.has("focus") ? readFocus(j.getAsJsonObject("focus")) : null,
                            j.has("shake") ? readShake(j.getAsJsonObject("shake")) : null});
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
        if (o.has("lens")) {
            for (JsonElement e : o.getAsJsonArray("lens")) {
                JsonObject j = e.getAsJsonObject();
                TrackKey<Focus> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(),
                        j.has("focus") ? readFocus(j.getAsJsonObject("focus")) : null);
                readTrackKey(j, k);
                t.lens().add(k);
            }
        }
        if (o.has("shake")) {
            for (JsonElement e : o.getAsJsonArray("shake")) {
                JsonObject j = e.getAsJsonObject();
                TrackKey<Shake> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(),
                        j.has("shake") ? readShake(j.getAsJsonObject("shake")) : null);
                readTrackKey(j, k);
                t.shake().add(k);
            }
        }
        if (o.has("grade")) {
            for (JsonElement e : o.getAsJsonArray("grade")) {
                JsonObject j = e.getAsJsonObject();
                TrackKey<Grade> k = new TrackKey<>(j.get("id").getAsInt(), j.get("t").getAsLong(),
                        j.has("grade") ? readGrade(j.getAsJsonObject("grade")) : null);
                readTrackKey(j, k);
                t.grade().add(k);
            }
        }
        if (o.has("actors")) {
            ActorJson.read(o.getAsJsonArray("actors"), t);
        }
        if (o.has("voices")) {
            for (JsonElement e : o.getAsJsonArray("voices")) {
                JsonObject j = e.getAsJsonObject();
                VoiceLine v = t.loadVoice(j.get("id").getAsInt(), j.get("file").getAsString(),
                        j.has("name") ? j.get("name").getAsString() : j.get("file").getAsString(), j.get("t").getAsLong(),
                        j.get("length").getAsLong());
                v.trimStartMs = j.has("trim") ? j.get("trim").getAsLong() : 0;
                v.actorId = j.has("actor") ? j.get("actor").getAsInt() : -1;
                v.gain = j.has("gain") ? j.get("gain").getAsDouble() : 1;
                v.positional = j.has("positional") && j.get("positional").getAsBoolean();
                if (j.has("lipSync")) {
                    JsonObject lip = j.getAsJsonObject("lipSync");
                    v.lipSensitivity = lip.has("sensitivity") ? lip.get("sensitivity").getAsDouble() : 0.5;
                    v.lipOpen = lip.has("open") ? lip.get("open").getAsDouble() : 0.12;
                    v.lipRound = lip.has("round") ? lip.get("round").getAsDouble() : 0.5;
                    v.lipHoldMs = lip.has("hold") ? lip.get("hold").getAsInt()
                            : LipSync.Settings.DEFAULT.minHoldMs();
                    v.voiceFilter = !lip.has("filter") || lip.get("filter").getAsBoolean();
                    v.lipSynced = lip.has("synced") && lip.get("synced").getAsBoolean();
                }
            }
        }
        boolean anyFocus = oldEffects.stream().anyMatch(x -> x[1] != null);
        boolean anyShake = oldEffects.stream().anyMatch(x -> x[2] != null);
        for (Object[] old : oldEffects) {
            Keyframe k = (Keyframe) old[0];
            Easing easing = k.easing == Easing.HOLD ? Easing.HOLD : Easing.LINEAR;
            if (anyFocus && t.lens().at(k.timeMs) == null) {
                Focus f = (Focus) old[1];
                if (f != null && f.mode() == Focus.Mode.TARGET && f.target() == null && k.lookAt != null) {
                    f = f.withTarget(k.lookAt.entity());
                }
                t.lens().set(k.timeMs, f).easing = easing;
            }
            if (anyShake && t.shake().at(k.timeMs) == null) {
                t.shake().set(k.timeMs, (Shake) old[2]).easing = easing;
            }
        }
        return t;
    }

    static JsonObject trackKey(TrackKey<?> k) {
        JsonObject j = new JsonObject();
        j.addProperty("id", k.id);
        j.addProperty("t", k.timeMs);
        j.addProperty("easing", k.easing.id());
        if (k.easing == Easing.CUSTOM) {
            JsonArray c = new JsonArray();
            for (double d : k.curve) {
                c.add(d);
            }
            j.add("curve", c);
        }
        return j;
    }

    static void readTrackKey(JsonObject j, TrackKey<?> k) {
        k.easing = Easing.byId(j.has("easing") ? j.get("easing").getAsString() : "smooth");
        if (j.has("curve")) {
            JsonArray c = j.getAsJsonArray("curve");
            for (int i = 0; i < 4 && i < c.size(); i++) {
                k.curve[i] = c.get(i).getAsDouble();
            }
        }
    }

    private static JsonObject focusJson(Focus focus) {
        JsonObject f = new JsonObject();
        f.addProperty("mode", focus.mode().id());
        f.addProperty("distance", focus.distance());
        f.addProperty("fStop", focus.fStop());
        if (focus.target() != null) {
            f.addProperty("target", focus.target().toString());
        }
        return f;
    }

    private static Focus readFocus(JsonObject f) {
        return new Focus(Focus.Mode.byId(f.has("mode") ? f.get("mode").getAsString() : "manual"),
                f.has("distance") ? f.get("distance").getAsDouble() : Focus.DEFAULT_DISTANCE,
                f.has("fStop") ? f.get("fStop").getAsFloat() : Focus.DEFAULT_F_STOP,
                f.has("target") ? UUID.fromString(f.get("target").getAsString()) : null);
    }

    private static JsonObject shakeJson(Shake shake) {
        JsonObject s = new JsonObject();
        s.addProperty("style", shake.style().id());
        s.addProperty("amount", shake.amount());
        s.addProperty("move", shake.move());
        return s;
    }

    private static JsonObject gradeJson(Grade g) {
        JsonObject o = new JsonObject();
        o.addProperty("exposure", g.exposure());
        o.addProperty("contrast", g.contrast());
        o.addProperty("saturation", g.saturation());
        o.addProperty("temperature", g.temperature());
        o.addProperty("tint", g.tint());
        o.addProperty("vignette", g.vignette());
        String[] names = {"shadows", "midtones", "highlights"};
        for (int i = 0; i < 3; i++) {
            Grade.Wheel w = g.wheel(i);
            if (!w.isNeutral()) {
                JsonArray a = new JsonArray();
                a.add(w.x());
                a.add(w.y());
                a.add(w.level());
                o.add(names[i], a);
            }
        }
        if (g.lut() != null) {
            o.addProperty("lut", g.lut());
            o.addProperty("lutStrength", g.lutStrength());
        }
        return o;
    }

    private static Grade readGrade(JsonObject o) {
        String[] names = {"shadows", "midtones", "highlights"};
        Grade.Wheel[] w = new Grade.Wheel[3];
        for (int i = 0; i < 3; i++) {
            JsonArray a = o.has(names[i]) ? o.getAsJsonArray(names[i]) : null;
            w[i] = a == null || a.size() < 3 ? Grade.Wheel.NEUTRAL
                    : new Grade.Wheel(a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble());
        }
        return new Grade(num(o, "exposure", 0), num(o, "contrast", 1), num(o, "saturation", 1), num(o, "temperature", 0),
                num(o, "tint", 0), num(o, "vignette", 0), w[0], w[1], w[2],
                o.has("lut") ? o.get("lut").getAsString() : null, num(o, "lutStrength", 1));
    }

    private static double num(JsonObject o, String key, double fallback) {
        return o.has(key) ? o.get(key).getAsDouble() : fallback;
    }

    private static Shake readShake(JsonObject s) {
        return new Shake(Shake.Style.byId(s.has("style") ? s.get("style").getAsString() : "handheld"),
                s.has("amount") ? s.get("amount").getAsDouble() : Shake.DEFAULT_AMOUNT,
                s.has("move") && s.get("move").getAsBoolean());
    }
}
