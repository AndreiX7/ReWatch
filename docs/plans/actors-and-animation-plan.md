# ReWatch 0.2 plan: actors, posing, puppets and talking

Status: plan only, nothing implemented. User decisions of 2026-12-20 are in section 10 and folded into the sections below. Branch `v0.2-actors`, `mod_version=0.2.0`.
Target: MC 1.21.1, NeoForge 21.1.251, Java 21. Client only. MIT. No new libraries are needed (everything below is
written in-house on top of vanilla, NeoForge, LWJGL/OpenAL and the JOrbis decoder the game already ships). No ReplayMod
code is used or consulted.

Class and method names below were checked against the current source tree and the decompiled 1.21.1 sources.

---

## 1. What 0.2 adds, in one paragraph

A replay gets **actors**. An actor is either a *recorded* entity (found by UUID, as `Attach` and `Keyframe.Target`
already do) or a *puppet* (a client-only entity that exists only because the timeline says so). Each actor has lanes
on the timeline: **Move** (puppets), **Animation** (pose keys, clips, pin, hide), **Mouth**, **Look**. A global
**Audio** lane holds imported voice lines that drive a mouth and are mixed into the exported MP4. Everything is a pure
function of `(timeline, replay time)`, like the camera path is today, so preview and export always agree.

## 2. Architecture

### 2.1 The one rule: derive, never mutate the recording

`ReplaySession` rebuilds the world from packets and restores it from `SnapshotStore` on backward seeks. Anything we
write into recorded entities would be lost or, worse, baked into the next snapshot (`WorldSnapshot.capture` walks
`level.entitiesForRendering()`). So:

- Recorded entities are **never modified persistently**. Poses, pins, hiding and scale are applied *at render time*
  and undone in the same frame.
- Puppets are **a projection of the timeline**, re-created on demand. They are not part of the recorded state and are
  excluded from snapshots.

### 2.2 New package layout

```
timeline/   Actor, ActorKind, PuppetSpec, Xform, Pose, PartPose3, Mouth, MouthStyle, Look, VoiceLine,
            PoseBlend (pure maths), ClipDef, ClipLibrary (pure), LipSync (pure), WavReader (pure)
actor/      ActorDirector (per-frame resolver + puppet lifecycle), FrameState, PuppetPlayer,
            PuppetFactory, SkinSource, EventScanner, VoicePlayer (OpenAL preview)
actor/rig/  Rig, PartTree (generic), BipedRig, RigRegistry, DragonRig, FacePresets
client/editor/actors/  ActorPanel, ActorLanes, PoseGizmo, ClipMenu, MouthEditor, AudioLane
mixin/      LivingEntityRendererMixin, EntityRenderDispatcherMixin, DragonModelMixin,
            LayerPoseSyncMixin(s)
```

`EditorScreen` (2,446 lines) and `TimelineWidget` (912 lines) only get thin hooks; the new UI lives in its own classes.

### 2.3 Per-frame flow: `ActorDirector`

One call per rendered frame, placed where the camera is already resolved:

- Live: `ClientEvents.onFrameStart` (both branches: free camera and `editor.isPreviewing()`), using the same
  `renderTime = session.timeMs() - 50 + partial * 50` the camera uses.
- Export: `ExportJob.frameStart()`, using `targetMs` (so motion-blur sub-frames and the six 360° faces each get the
  right moment).

`ActorDirector.applyFrame(timeline, replayMs, partial, cameraPose)`:

1. `syncPuppets(level, replayMs)`: for every puppet actor whose dimension matches `level.dimension()` and whose visible
   range covers `replayMs`, make sure its entity exists in `mc.level` (create if missing), else remove it. Idempotent,
   so backward seeks (`ReplaySession.restore` → `clearWorld` removes every entity), dimension changes
   (`ClientboundRespawnPacket` gives a new level) and snapshot restores need no special cases.
2. Drive each puppet: set `x/y/z` and `xo/yo/zo` to the same evaluated position (partial tick then has no effect),
   `yRot/yBodyRot/yHeadRot` and their `O` twins, `tickCount = floor(replayMs / 50)`, `hurtTime`, pose flags, equipment.
   Puppet entity ticks are cancelled through NeoForge's `EntityTickEvent.Pre` (fired in
   `ClientLevel.tickNonPassenger`), so nothing but the director moves them. This also works while paused (the tick
   rate manager is frozen then, see `ReplaySession.applyTickRate`), which is when the user is editing.
3. Build `FrameState`: `Int2ObjectOpenHashMap<Resolved>` by entity id, holding for each actor the resolved root
   transform, part poses, mouth, hidden flag, pin offset, head look. The render hooks only do a map lookup.

When there are no actors the map is empty and every hook returns after one `isEmpty()` check; outside a replay
(`!ReplaySession.isActive()`) the hooks return immediately.

### 2.4 Render hooks (new mixins, all in `rewatch.mixins.json`)

| Hook | Where (verified) | What it does |
|---|---|---|
| `EntityRenderDispatcherMixin.shouldRender` HEAD, cancellable | `EntityRenderDispatcher.shouldRender(E, Frustum, x, y, z)` | Returns `false` for hidden actors; returns `true` for pinned actors (their drawn place differs from their real bounding box, so frustum culling, including Sodium's, must not drop them). Injecting at the dispatcher runs before the renderer's own check. |
| `EntityRenderDispatcherMixin.render` | `EntityRenderDispatcher.render(E, x, y, z, yaw, partial, PoseStack, MultiBufferSource, light)` | Cancels hidden actors (belt and braces for shadow passes). Adds the pin offset to `x/y/z`. Applies the root transform for entities that are *not* drawn by `LivingEntityRenderer` (Ender Dragon, modded renderers, non-living entities). |
| `LivingEntityRendererMixin` A | `LivingEntityRenderer.render`, `@At(INVOKE setupRotations, shift = AFTER)` | Root transform (lie flat, lean, offset, scale) in the body's own frame: after the body yaw, before the `scale(-1,-1,1)` flip, inside the renderer's own `pushPose`, so the name tag drawn by `super.render` stays upright. |
| `LivingEntityRendererMixin` B | same method, `@At(INVOKE EntityModel.setupAnim, shift = AFTER)` | Saves each touched part with `ModelPart.storePose()`, then applies the resolved part poses through the entity's rig. Runs after vanilla (and after other mods that animate in `setupAnim`), before `renderToBuffer` and before the layers. |
| restore | `RenderLivingEvent.Post` (NeoForge event, no mixin) | `ModelPart.loadPose(saved)` for every touched part, so a model shared between entities never leaks a pose. Also restores head rotation and walk speed if they were borrowed (see 2.7). |
| `LayerPoseSyncMixin`s, `require = 0` | after the `setupAnim` call in `RenderLayer.coloredCutoutModelCopyLayerRender`, `SaddleLayer`, `EnergySwirlLayer`, `SlimeOuterLayer`, `HorseArmorLayer`, `LlamaDecorLayer`, `WolfArmorLayer`, `BreezeWindLayer` | These layers own a second model and animate it themselves, so without this the wool, drowned/stray outer skin, saddle, wither/creeper charge would not follow a pose. Armour and held items need nothing: `HumanoidArmorLayer` copies part poses from the parent model and `ItemInHandLayer` uses `translateToHand`. |
| `DragonModelMixin` | `EnderDragonRenderer.DragonModel.renderToBuffer` | Hand rig, see 2.6. |

Mouth overlay needs **no mixin**: it is a normal `RenderLayer` added in `EntityRenderersEvent.AddLayers`
(`getSkins()`/`getSkin(model)` for both player models, `getEntityTypes()`/`getRenderer(type)` for every
`LivingEntityRenderer`).

Access transformer additions (`META-INF/accesstransformer.cfg`): `ModelPart.children` (to list part names),
`AgeableListModel.headParts()/bodyParts()`, `LivingEntity.setLivingEntityFlag`, `Player.DATA_PLAYER_MODE_CUSTOMISATION`.

### 2.5 Rigs: generic part tree first, hand rigs only where the model forces it

`Rig` turns "bone id → transform" into `ModelPart` field writes. `RigRegistry.forModel(EntityModel)` picks one, cached
per model instance.

1. **`PartTree` (generic, no per-mob code).** Bones are the model's own parts, addressed by path
   (`root/bone/body/head`).
   - `HierarchicalModel` (40+ vanilla models, including **Wither**, **Warden**, **Guardian/Elder Guardian**, Ravager,
     Breeze, Blaze, Villager, Illagers, Iron Golem, Sniffer, Camel, Frog): walk `root()` through `ModelPart.children`.
     Rotating a parent carries its children because the tree is real.
   - `AgeableListModel` / `QuadrupedModel` / `ListModel` / plain `EntityModel` (cow, pig, sheep, horse, wolf, cat, fox,
     chicken, bee, hoglin, llama, rabbit, shulker...): there is no `root()`, so the model's `ModelPart` fields are
     found by reflection and named by field name (NeoForge 1.21.1 runs on official names at runtime, so `head`,
     `rightHindLeg` are stable), then walked through `children`.
   - Modded models built on `ModelPart` work the same way without us knowing them.
2. **`BipedRig` (one hand-written class, data-configured).** Needed because in `HumanoidModel` the head, body, arms
   and legs are *siblings*: rotating `body` does not carry the head and arms. The rig adds virtual bones
   `hips → torso → {head, left_arm, right_arm}` and `hips → {left_leg, right_leg}`, composes rotations as quaternions
   and writes back each part's position and ZYX Euler angles (the order `ModelPart.translateAndRotate` uses).
   It also re-copies the player's outer layer afterwards (`PlayerModel.leftSleeve/rightSleeve/leftPants/rightPants/
   jacket`, `hat`), which vanilla copies at the end of `setupAnim`.
   Used for: `PlayerModel` and every `HumanoidModel` subclass (zombies, skeletons, piglins, enderman, armour stand,
   drowned, giant), and, through a small part-name table, the flat-sibling hierarchical bipeds: `VillagerModel`,
   `IllagerModel`, `WitchModel`, `IronGolemModel`. Limb clips (stagger, fall, get up) are authored once for this rig.
3. **`DragonRig` (hand rig, code, fully poseable).** See 2.6.
4. **Root only.** Anything not built on `ModelPart` (GeckoLib mobs, Epic Fight) gets the root transform, pin, hide,
   scale and head look, but no limb posing. The UI says so on the actor.

So the complete list of hand-written rigs is: **BipedRig** and **DragonRig**. Wither, Warden and Elder Guardian are
generic.

### 2.6 Bosses

- **Wither**: `WitherBossModel` is hierarchical (`ribcage`, `tail`, `center_head`, `right_head`, `left_head`).
  Generic. The armour swirl is covered by the `EnergySwirlLayer` sync.
- **Warden**: hierarchical with keyframe animations; `setupAnim` resets every part first, so our pose applied after it
  is clean each frame. Generic.
- **Elder Guardian**: `GuardianModel`, hierarchical. Generic (spikes and tail keep animating unless overridden).
- **Ender Dragon (fully poseable, user decision).** `EnderDragonRenderer extends EntityRenderer` (not a living
  renderer) and `DragonModel.setupAnim` is empty: all animation happens inside `renderToBuffer`, where the same
  `neck` part is re-posed and drawn in a loop (5 neck segments, 12 tail segments), followed by the wings and legs.
  A generic part tree cannot address those repeated draws, so the dragon gets its **own draw path**:
  - `DragonModelMixin` cancels `renderToBuffer` only when the dragon is an actor with any pose keys (or a puppet);
    otherwise vanilla runs untouched.
  - `DragonRig.render` is our own re-implementation of the dragon's draw order, written fresh (decompiled code is read
    for behaviour only, never pasted). It first computes the vanilla procedural pose for this frame (flap phase from
    `flapTime`, neck/tail sway from `getLatencyPos`) as the base, then applies the actor's keys on top.
  - Bones exposed: `body`, `neck_1..neck_5`, `head`, `jaw`, `tail_1..tail_12`, `left_wing`, `left_wing_tip`,
    `right_wing`, `right_wing_tip`, and per leg (`front_left`, `front_right`, `hind_left`, `hind_right`):
    `leg`, `leg_tip`, `foot`. Each bone supports override and additive poses like every other rig, plus
    "follow vanilla" per bone so you can, say, pose only the head while the wings keep flapping.
  - Chain helpers in the gizmo: dragging `neck_5`/`tail_12` with the *chain* toggle spreads the rotation along the
    whole neck or tail (falloff slider), so posing 17 segments is not 17 drags.
  - The jaw gives the dragon a real talking mouth (Mouth lane maps open/half/O to jaw angles).
  - A puppet dragon also needs `DragonPuppetDriver`: the vanilla base pose reads heading and height from the
    `positions` ring buffer via `getLatencyPos`, so the driver fills that buffer from the keyframed path each
    frame; `dragonDeathTime` is settable for the death rays. The dragon's eye/emissive layer and death beams are
    drawn by our path too, in the same pass, so shaders see the same render types vanilla uses.
- Root clips (fall over, lie still, jolt, knockback) work on all of them.

### 2.7 How a pose combines with vanilla animation

Per bone, a key stores `rotation (degrees XYZ)`, optional `offset (px)`, optional `scale`, a `mode` and a `weight`:

- `OVERRIDE` (default): `result = slerp(vanilla, key, weight)`. Weight 1 replaces vanilla for that bone.
- `ADDITIVE`: `result = vanilla * (key ^ weight)`. Used for jolts and head tilts that should ride on top of walking.
- Bones not named in a key are left to vanilla.

Between two keys: per-bone quaternion slerp using the left key's easing (`TrackKey.blend`, including custom curves).
A bone present in only one of the two keys fades its weight to 0 across the segment. A key with a `null` value means
"back to vanilla from here", matching what `null` means on the lens/shake/grade tracks. All of this is `PoseBlend`,
pure maths with unit tests.

Options on a pose key (they matter most for recorded entities):

- **Pin in place**: the key stores the anchor `{x, y, z, bodyYaw}` captured when the key was made (same idea as
  `Attach.fallback`). While the key is active the dispatcher hook draws the entity there instead of where the
  recording has it. Stored, so it does not depend on `AnchorHistory` having seen that moment.
- **Freeze own animation**: zeroes `entity.walkAnimation` speed in `RenderLivingEvent.Pre` and restores it in `Post`,
  so legs do not keep walking while the body lies flat.
- **Head look** (Look lane): for any living entity the director borrows `yHeadRot/xRot` (and their `O` twins) in
  `Pre` and restores them in `Post`; vanilla's own head logic then turns the head, which works for every mob,
  modded ones included, with no rig. Target: an entity UUID, a point, or the camera.

## 3. Puppet actors

- **Creation** (`PuppetFactory`): players are `PuppetPlayer extends RemotePlayer` (constructor
  `RemotePlayer(ClientLevel, GameProfile)`), overriding `getSkin()` (vanilla falls back to `DefaultPlayerSkin` when
  there is no `PlayerInfo`, so no tab-list entry is needed) and with all skin layers switched on. Mobs are
  `EntityType.create(level)`, exactly what `ClientPacketListener.createEntityFromPacket` does. Added with
  `ClientLevel.addEntity`. No server, no packets.
- **Ids**: recorded ids come from the server counting up from 1; the camera is `PacketFilter.CAMERA_ENTITY_ID =
  Integer.MAX_VALUE - 7`. Puppets use `0x6000_0000 + 16 * n`, a block of 16 per puppet because multipart entities
  (Ender Dragon) give their parts `id + 1..`. `ClientLevel.addEntity` silently removes an existing entity with the
  same id, so two guards: check `level.getEntity(id) == null` before adding, and if a recorded
  `ClientboundAddEntityPacket` ever lands in the puppet range (plugin NPCs sometimes use very high ids),
  `ReplaySession.deliverPacket` tells the director to move that puppet to a new block. The puppet's **UUID** is fixed
  in the timeline, and UUID is what `Attach`, `Keyframe.Target` and `Focus.target` use, so the camera can attach to,
  look at and focus on puppets with no further work.
- **Seeking and snapshots**: `WorldSnapshot.capture` gets an overload with an entity filter; `ReplaySession.
  captureSnapshot` passes "not a puppet". (The recorder keeps calling the unfiltered one.) Puppets come back through
  `syncPuppets` on the next frame. `ReplaySession.anchor/anchorSeen/locate` answer for puppets straight from the
  actor's keyframed path (exact at any time) instead of `AnchorHistory`.
- **Movement**: a Move lane of `Track<Xform>` keys (position, body yaw, scale). Positions are joined with the same
  Hermite curve the camera path uses (the helper is lifted out of `PathEvaluator`), easings as elsewhere. Optional
  "walk cycle from path speed" feeds `walkAnimation` so legs move when the puppet travels.
- **Appearance**:
  - Player skin: *copy a recorded player* (stores the profile's `textures` property; the game's `SkinManager` loads
    it as for any player), or *PNG file* (copied into the recording's asset folder, registered as a `DynamicTexture`),
    wide/slim switch, or *by player name* (user decision): a lookup of the name's profile and textures on
    Mojang's public profile service, made only when the user types a name and presses Look up, never in the
    background. The result (profile id + signed `textures` property) is stored in the timeline, so the replay never
    needs the network again; the skin image itself is cached in the asset folder. Offline or not found: a clear
    message and the default skin. Rate-limit friendly (one request per lookup, cached per name for the session).
  - Mob: *pick a type* (default look, baby toggle), or *copy a recorded entity*: its synced data and equipment are
    captured with the existing `WorldSnapshot.entityState`, encoded with `PacketCodec.encode` and stored base64 in
    the timeline. That is the path snapshots already use, so sheep colours, villager professions and modded variants
    come along for free. (Registry ids inside are only valid for this recording, which is fine: a timeline belongs
    to one recording.)
  - Equipment per slot via `setItemSlot`; later a Gear lane for "draw bow", "raise shield", "swing arm", "crouch"
    (living-entity flags and `Pose`).
- **Stand-in workflow** (the "shot by an arrow and falls flat" case), one menu item on a recorded entity:
  *Replace with puppet from here* = create a puppet copying its look and current place, add a hide key on the real
  entity at the playhead, select the puppet. Hide is a `Track<Boolean>`-style range on the recorded actor.

## 4. Data model and file format

### 4.1 Model (all in `timeline/`, owned by `Timeline`)

```
Timeline
  + List<Actor> actors
  + List<VoiceLine> voices
Actor
  int id (Timeline.newId)      UUID entity        ActorKind kind (RECORDED | PUPPET)      String name
  PuppetSpec puppet?           { type, dimension, skin, slim, appearance(base64), gear, showName, visibleFrom/To }
  MouthStyle mouthStyle?       { preset | x, y, width, depth, skin/lip/inside colours }
  Track<Xform>   move          puppets only
  Track<Pose>    pose          Animation lane; Pose = { bones: Map<String, PartPose3>, root, pin?, freeze, hurtFlash }
  Track<Mouth>   mouth         Mouth = { shape: CLOSED|HALF|OPEN|O|SMILE, voiceId? }
  Track<Look>    look
  Track<Boolean> hidden        recorded only
VoiceLine { id, file, startMs, gain, actorId?, positional, trimStart, trimEnd }
```

`Track<T>` and `TrackKey<T>` are reused unchanged (ids from the owning timeline, easing and custom curve per key).
`Track`'s constructor is package-private, which is why `Actor` lives in `timeline/`. `Timeline.copy()` must copy actors
and voices. Clips are not a separate object: applying a clip inserts ordinary pose keys that share a `group` id, so
they move and delete together but stay hand-editable (see open question 2).

### 4.2 JSON (`TimelineJson`)

- New optional arrays `"actors"` and `"voices"` per timeline. Absent means none, so **0.1 files load unchanged**; the
  existing legacy handling (`follow`, per-keyframe `focus`/`shake`) stays.
- Reuse the private helpers `trackKey(...)`/`readTrackKey(...)` for every new lane.
- `FORMAT` becomes 2 only when a file actually contains actors or voices; the reader accepts 1 and 2. 0.1 does not
  check `format` and would drop the new arrays if it saved the file, so on the first 0.2 save of a 0.1 timeline a
  `.bak` copy is kept beside it.
- Audio, skin PNGs live in `<recording name>.assets/` beside the timeline (new `RecordingFiles.assetsDir`, moved and
  trashed together with the recording like `timelineFile` is today).

### 4.3 Undo

`UndoStack` snapshots the whole timeline as JSON, so actors and voices are undoable as soon as `TimelineJson` writes
them. Two adjustments: undo entries use compact JSON (a lip-synced line is hundreds of keys), and gizmo drags follow
the existing pattern of one `beginEdit` at mouse-down. `EditorState.replaceActive` clears actor/key selections that no
longer exist.

## 5. Editor UI (Studio style: `Theme`, `StudioButton`, `StudioField`, `Segmented`, `Toggle`, `StudioMenu`)

- **Timeline rows.** `TimelineWidget.Lane` is a fixed enum today. It becomes a row list: the fixed lanes as now, then
  one foldable group per actor (header row with name, eye toggle, mouth/skin chip) with its sub-lanes Move, Animation,
  Mouth, Look, then the global Audio lane. The lane area gets vertical scrolling and a height cap
  (`EditorScreen.timelineHeight()`). Keys reuse `keyShape` (circle/square/diamond by easing); new colours in `Theme`.
  This is the largest change to existing code.
- **Adding actors.** "+ lane" (`openLaneMenu`) gains *Animate an entity...* (opens the existing `EntityPicker`) and
  *New puppet...* (player or mob type, placed where the camera looks). Right-click an entity in the world: *Animate*,
  *Replace with puppet from here*.
- **Inspector** (`ActorPanel`, built with the existing `section(...)` foldables and number fields): actor settings;
  for a pose key the bone list with X/Y/Z fields, mode, weight, Pin, Freeze, easing rows (`trackKeyRows`).
- **Gizmo** (`PoseGizmo`): while an actor is selected, its parts' matrices are captured during the render hook with
  `ModelPart.visit`; a click in the world (`EditorScreen.inWorld`) ray-tests the part cubes and selects a bone; three
  rotation rings are drawn at the pivot from `RenderLevelStageEvent` (next to `PathRenderer`), dragging a ring turns
  the bone about that axis, Shift snaps to 5°. Changing a bone with no key under the playhead creates one.
- **Clip and pose library** (`ClipMenu`): a `StudioMenu` with built-ins (arrow hit + stagger, fall face-down, fall on
  back, knockback stumble, dying collapse, lie still, get up) and the user's saved poses/clips; parameters: direction
  (dial), strength, length, mirror. "Save pose" / "Save clip from selection" write JSON to `config/rewatch/library/`.
  Built-ins ship as JSON under `assets/rewatch/`. Root-only clips are offered for every entity; limb clips only where
  the rig is a `BipedRig`.
- **Event markers**: small glyphs on the actor's Animation lane; clicking one opens the clip menu filtered to
  matching clips with the direction prefilled. Nothing is added without a click.
- **Mouth**: `MouthEditor` shows the face (8×8 for players) enlarged; click to place the mouth, pick width and
  colours (eyedropper reads the skin texture back once), choose "on face" or "over hat layer". Mouth keys are placed
  with five shape buttons or number keys while playing.
- **Audio lane**: drag a file onto the window (`Screen.onFilesDrop`, which vanilla screens already receive) or
  *Import voice line...*; shows a waveform block, draggable in time, with actor, gain, Positional toggle and
  *Lip sync* / *Re-sync* buttons.

## 6. Events found in the recording (`EventScanner`)

Runs once in the background when the editor opens, over `RecordingReader.openPackets()`. To avoid decoding chunks it
reads only the leading packet id of each `PacketRecord` and fully decodes just: `ClientboundAddEntityPacket` (id →
UUID and type), `ClientboundDamageEventPacket` (`entityId`, `sourceDirectId`, `sourcePosition`),
`ClientboundHurtAnimationPacket` (`yaw`), `ClientboundEntityEventPacket` (3 = death), and
`ClientboundSetEntityMotionPacket` within a few ticks of a damage event (knockback). Output per UUID: time, kind
(hurt / arrow hit / knockback / death) and direction. An arrow hit is a damage event whose direct source id is an
arrow; its direction comes from the source position or the arrow's last motion. The recording player's own events
come through the same packets as synthesised by `SelfPlayerSynth`, to be verified in phase 4.

## 7. Talking

### 7.1 Mouth overlay (`MouthLayer`)

A render layer that draws, in the head's space (`HeadedModel.getHead().translateAndRotate`, or the preset's head
part), a small patch of skin-coloured pixels covering the painted mouth and then the shape, as flat quads on the
skin's own pixel grid (1/16 block for players), a hair in front of the face (or in front of the hat layer). It uses an
ordinary entity render type and the frame's `MultiBufferSource`, so lighting, shadows and shader packs treat it as
part of the entity. Shapes are tiny pixel tables: closed (1 row), half, open, O, smile; colours: lip, inside, teeth.

- Players: per-actor position/width/colours, because skins differ.
- Mobs: `FacePresets` data (head part, which face, anchor, width): villagers, wandering trader, illagers and witch
  (under the nose), zombie family, skeletons, piglins, enderman, creeper, iron golem, wither (three heads), warden.
  Others: place by hand with the same editor.
- Real jaws instead of an overlay where a model has one: Ender Dragon (`jaw`, via `DragonRig`), and by part name on
  the generic tree for ravager, horse family, fox, sniffer and others that have a `mouth`/`jaw` part. The mouth shape
  maps to an opening angle.

### 7.2 Voice lines and lip sync

- **Decoding** (`WavReader`, pure): own RIFF reader: PCM 8/16/24/32-bit, 32-bit float, `WAVE_FORMAT_EXTENSIBLE`, mono
  or stereo, any rate, skipping unknown chunks, into the existing `SoundMix.Clip(float[], channels, rate)`. OGG works
  through the `JOrbisAudioStream` path `SoundCapture.decode` already uses. If FFmpeg is present (`FfmpegLocator`),
  any other format is converted to WAV on import.
- **Lip sync** (`LipSync`, pure, deterministic):
  1. Mix to mono; RMS over 20 ms windows every 10 ms.
  2. Normalise to the line's 95th-percentile level; convert to 0..1.
  3. Gate with hysteresis (opens at 0.12, closes at 0.07) so breath and noise keep the mouth shut.
  4. Smooth: 30 ms attack, 80 ms release.
  5. Quantise: closed / half (< 0.45) / open. Where low-band energy clearly dominates (rounded "oo/oh" sounds,
     two Goertzel bands), use O instead of open. Smile is never produced automatically.
  6. Enforce a minimum hold of 60 ms and merge shorter gaps, so the mouth does not flicker; emit hold-style keys.
  Keys are written to the actor's Mouth lane tagged with the voice id: fully hand-editable, and *Re-sync* replaces
  only keys carrying that tag.
- **Preview**: `VoicePlayer` plays the clip through LWJGL OpenAL on the game's audio context (a static buffer and one
  source; seeking sets the sample offset; silent while scrubbing, exporting or fast-forwarding).
- **Export**: `ExportJob.soundtrack()` calls `SoundCapture.mix(timeMap, duration)`; that method gains the voice
  lines as extra `SoundMix.Voice`s. `SoundMix.Voice` gets a `fixedRate` flag: such a voice advances in *video* time
  from the video moment of its start, so speech is not slowed or pitched by speed ramps (other sounds keep following
  replay speed as now). Positional lines get a position key per tick from their actor (panned and attenuated like any
  mono sound); non-positional lines play centred at full level. The mix is a pure function of files and timeline, so
  exports are repeatable; `SoundMixTest` is extended.
- Mouth keys live in replay time while speech runs in video time: at speed 1 they coincide; if the speed track is
  changed under a line afterwards, the line shows a "re-sync" badge.

## 8. Compatibility risks

| Area | Risk | Handling |
|---|---|---|
| Sodium 0.8 | Its faster cuboid rendering still reads `ModelPart` position/rotation fields at draw time, so poses apply. Its entity culling could drop a pinned entity. | Dispatcher-level `shouldRender` override; verified in phase 0. |
| Iris 1.8 | Entities are drawn again in the shadow pass. | Hooks are stateless per frame and restore after each draw, so both passes pose identically. Mouth overlay goes through normal entity buffers. Check z-fighting of the overlay under two shader packs in phase 0. |
| playerAnimator / Emotecraft / Better Combat / Not Enough Animations | They animate inside `PlayerModel.setupAnim`. | We apply after `setupAnim` returns, so an override wins and weights below 1 blend over their result. |
| Entity Model Features / Fresh Animations | Replaces part trees and names. | The generic tree reads whatever parts exist at render time; saved poses name bones that may be missing, which are skipped with a note on the actor. BipedRig falls back to generic if a required part is absent. |
| GeckoLib and other non-`ModelPart` mobs, Epic Fight | No parts to pose. | Root transform, pin, hide, scale, look only; stated in the UI. |
| Layers with their own models | Listed in 2.4. Modded layers of this kind will not follow limb poses. | `require = 0` mixins for vanilla; root transform always applies. |
| Create contraptions, Distant Horizons | Not living entities / not entities. | Untouched; hide and root transform still work on any entity. |
| Capes and elytra | Drawn with their own transforms from the body. | Follow the root transform, not a torso bend. Known limitation. |
| Entity id clash | 2.1 billion-range ids used by plugin NPCs. | Guards in section 3. |
| Mixins | New targets: `LivingEntityRenderer`, `EntityRenderDispatcher`, `EnderDragonRenderer$DragonModel`, layer classes. | Required ones `require = 1` with a clear log line; layer and dragon ones optional so an incompatible mod degrades instead of crashing. |

## 9. Phases

Each phase ends in a jar the user can test in game. Sizes are relative (S = 1, M = 2, L = 3-4).

| # | Phase | Size | Testable in game | Unit-testable pure pieces |
|---|---|---|---|---|
| 0 | **Look-and-feel POC / spike.** The two render mixins, a hard-coded "fall flat" pose and a mouth overlay cycling its shapes on the entity under the crosshair (debug key). No UI, no saving. | S | See a player, zombie, villager, wither, warden and the dragon's jaw posed and "talking", with and without Sodium + Iris shaders. Decide on the look before anything is built on it. | none |
| 1 | **Actors core.** `Actor`, tracks, JSON v2, undo, `ActorDirector`, dispatcher mixin; root transform, pin, hide, scale, freeze on recorded entities; actor rows on the timeline; inspector with numbers. | M | Make a recorded mob lie flat and stay put for a few seconds, hide another; scrub, seek backwards, export: all agree. Open a 0.1 timeline unharmed. | `TimelineJson` round trip and 0.1 back-compat, `PoseBlend` root maths, pin anchor |
| 2 | **Rigs, pose keys, gizmo.** `PartTree`, `BipedRig`, layer sync, pose keys with override/additive, gizmo and bone fields, save/load pose. | L | Pose a player's arms and torso with the rings; armour and held item follow; pose wither heads and warden arms through the generic tree. | quaternion/Euler ZYX round trip, `BipedRig` chain, key blending with missing bones |
| 3 | **Puppets.** `PuppetFactory`, `PuppetPlayer`, sync, Move lane, skins, copy look, equipment, snapshot filter, locator answers, *Replace with puppet from here*. | L | Add a player puppet with a copied skin and a mob puppet, walk them along a path, attach the camera to one, seek back and forth, change dimension, export. | id allocation, Move path evaluation, puppet spec JSON |
| 4 | **Clips and event markers.** Clip format and library, six built-ins, parameters, `EventScanner`, markers and menu. | M | Click the arrow-hit marker on a player, pick "arrow hit + fall on back", get the full stand-in shot in three clicks. | clip instancing (direction, mirror, strength), scanner on a synthetic packet stream |
| 5 | **Mouth.** `MouthLayer`, `MouthEditor`, presets, Mouth lane, jaw mapping. | M | Key a short "conversation" by hand on a player, a villager and a dragon. | shape tables, preset lookup |
| 6 | **Voice and lip sync.** `WavReader`, Audio lane, drop import, `VoicePlayer`, `LipSync`, `SoundMix` fixed-rate voices, export. | M | Drop a WAV, watch the mouth follow it, fix two keys by hand, export and hear it in the MP4, also across a slow-motion ramp. | `WavReader` formats, `LipSync` on synthetic signals, `SoundMix` fixed-rate and positional voice |
| 7 | **Look-at, gear, polish.** Look lane (entity/point/camera), Gear lane (bow draw, shield, swing, crouch), compat pass with the animation mods above, help overlay text, lang keys. | M | A player turning its head to follow the camera; drawing a bow. | look-angle maths with clamps |
| 8 | **Fully poseable Ender Dragon.** `DragonModelMixin` (cancel when posed), `DragonRig` own draw path with every bone, chain helpers in the gizmo, jaw on the Mouth lane, `DragonPuppetDriver`, death rays, shader check. | L | Puppet dragon flying a path, head chain turning to look at the camera, tail curled by hand, wings frozen mid-beat, roaring with the jaw; same frame in preview and export, with and without Iris. | dragon bone chain maths (chain spread, falloff), latency buffer fill from a path |

Order rationale: phase 0 (the web POC `docs/mockups/talking-mouth-poc.html` already covers the mouth look; the in-game
spike still proves the hooks) answers the "what will it look like" question cheaply and proves the hooks under shaders
before any data model depends on them; 1 to 3 deliver the stand-in use case; 4 makes it fast; 5 and 6 are independent
of 2 to 4 and could be pulled earlier if talking matters more.

## 10. Decisions (user, 2026-12-20)

1. **Voice under slow motion:** voice lines keep their natural speed and pitch (fixed-rate `SoundMix.Voice`).
2. **Clips:** inserted as a group of ordinary, editable pose keys sharing a `group` id (no linked clip blocks).
3. **Non-biped mobs:** per-part posing through the generic part tree, ready-made limb clips for two-legged models
   only, whole-body moves for mobs not built on `ModelPart`. Accepted for 0.2.
4. **Ender Dragon:** fully poseable, with its own draw path (section 2.6, phase 8).
5. **Puppet skins:** copy from a recorded player, PNG file, and lookup by player name (on demand, cached, section 3).
6. **Where edits show:** whenever a replay is open, with an on/off eye toggle (global and per actor).
7. **POC:** the mouth look is shown by `docs/mockups/talking-mouth-poc.html` (pixel overlay, 8x8 vs 16x16, lip sync
   from a WAV, hand-edited lane). Talking options chosen: pixel mouth overlay + lip sync from voice lines, simple
   pixel style, no speech bubbles or subtitles.
