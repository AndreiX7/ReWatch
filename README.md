# ReWatch

![ReWatch: Play first, film later.](docs/images/banner.jpg)

**ReWatch is in Beta.** It's ready to use, but you may run into bugs or things that don't work as expected. If something goes wrong, please [report it](https://rewatch.wendify.net/docs/report) so it can be fixed.

Record your Minecraft sessions. Fly a camera through them along a keyframed path, pose and add characters, give them voices, then export the result as a video.

ReWatch is a client-side mod for **Minecraft 1.21.1** on **NeoForge 21.1.251 or newer**. It records what the server sends you, so it works in singleplayer and on any server, with no server-side install.

| ![A player sneaks past a Warden in the dark](docs/images/warden.jpg) | ![A player with a trident in front of an exploding ship](docs/images/ship-explosion.jpg) |
|---|---|
| ![A player leaps above the Ender Dragon](docs/images/dragon-leap.jpg) | ![A player runs from piglins with stolen gold](docs/images/gold-heist.jpg) |
| ![A player jumps ahead of an explosion between walls of TNT](docs/images/tnt-tunnel.jpg) | ![A player leaps over a crowd of zombies at sunset](docs/images/sunset-leap.jpg) |

*Scenes recorded and filmed with ReWatch, using the Photon shader pack and, in some of them, Distant Horizons. Neither is included.*

## Features

*Most screenshots below were taken with shader packs, which are not included.*

**Recording**

| ![Recording: the time is shown in the corner](docs/images/features/recording.jpg)<br>Recording: the time is shown in the corner | ![F7 drops a marker](docs/images/features/marker.jpg)<br>F7 drops a marker |
|---|---|

- Press F6 to start or stop recording at any time, including partway through a session. The world around you is captured at that moment, so the recording starts complete.
- Auto-record can start on joining a world or a server (off by default).
- Press F7 to drop a marker; markers show on the timeline later.
- Chat is recorded, and can be left out of an export.
- Recordings are crash-safe. A recording cut short by a crash is recovered the next time you open the replay browser.

**Playback**

| ![The replay browser](docs/images/features/replay-browser.jpg)<br>The replay browser | ![Seeking to the moment a firework bursts](docs/images/features/seek.jpg)<br>Seeking to the moment a firework bursts |
|---|---|
| ![Depth of field: focus on the hut, with the archer blurred in front](docs/images/features/focus.jpg)<br>Depth of field: focus on the hut, with the archer blurred in front | ![A TNT explosion in slow motion](docs/images/features/slow-motion.jpg)<br>A TNT explosion in slow motion |

- Open the replay browser from the title screen (the ▶ button). It shows thumbnails, search, rename and delete.
- Play, pause and change speed from 0.05× to 16×.
- Seek anywhere, also while paused: carts, mobs, text and even smoke are as they were at that moment. Snapshots taken during playback make going back fast.
- Fly a free camera, tilt it (roll), zoom it (field of view), or watch through any player's or mob's eyes.
- **Depth of field** like a real lens: set the focus distance and f-stop, click anything to focus on it, keep a player or mob in focus as it moves, or autofocus on the middle of the picture. Zooming in blurs more, as on a real camera. Open the lens panel with the ◎ button.

**Camera editor** (press M)

| ![Camera keyframes and the path between them](docs/images/features/camera-path.jpg)<br>Camera keyframes and the path between them | ![One timeline with lanes for everything](docs/images/features/timeline.jpg)<br>One timeline with lanes for everything |
|---|---|
| ![Attaching the camera: pick from a list of what is nearby](docs/images/features/attach.jpg)<br>Attaching the camera: pick from a list of what is nearby | ![A speed key slows this moment down to 0.02×](docs/images/features/speed.jpg)<br>A speed key slows this moment down to 0.02× |
| ![Before colour grading](docs/images/features/grade-before.jpg)<br>Before colour grading | ![After colour grading](docs/images/features/grade-after.jpg)<br>After colour grading |
| ![Time of day: noon](docs/images/features/time-as-noon.jpg)<br>Time of day: noon | ![The same moment at sunset](docs/images/features/time-sunset.jpg)<br>The same moment at sunset |
| ![Dolly zoom, start: the camera is close, with a wide lens](docs/images/features/dolly-near.jpg)<br>Dolly zoom, start: the camera is close, with a wide lens | ![Dolly zoom, end: the camera is far away, and the subject keeps its size](docs/images/features/dolly-far.jpg)<br>Dolly zoom, end: the camera is far away, and the subject keeps its size |
| ![The camera key behind it, with Keep subject size on](docs/images/features/dolly-key.jpg)<br>The camera key behind it, with Keep subject size on | ![A lens key: focus distance and f-stop](docs/images/features/lens-key.jpg)<br>A lens key: focus distance and f-stop |
| ![A shake key: an impact as the dragon lands](docs/images/features/shake-key.jpg)<br>A shake key: an impact as the dragon lands | ![A grade key: basic settings, colour wheels and LUT](docs/images/features/grade-key.jpg)<br>A grade key: basic settings, colour wheels and LUT |

- One timeline holds everything. Camera keyframes sit on the replay's own time, so there are no separate time keyframes to line up.
- Lanes for the camera, lens, shake, grade, speed and markers, and for characters and voice lines (below). Most lanes appear once used, or add one with **+ lane**. The shape of each key shows its easing (round: smooth, square: hold, diamond: the rest), and each lane draws what it does: focus distance, shake strength, speed.
- Easing per keyframe: smooth (flows through), linear, ease in, out and in-out (sine, quad, cubic, expo), back, elastic, bounce, hold (a cut), or a custom curve you shape with two handles.
- Smooth curved paths or straight lines, with an "even speed" option for constant camera speed.
- A **speed track** with its own keys for slow motion, speed ramps and fast-forward.
- **Look at** a player, mob or spot, and an **orbit** button that circles it.
- **Zoom in millimetres**, like a real lens (full frame: 14–24 mm wide, 50 mm natural, 85–135 mm close-up), with the field of view beside it, one-click lens buttons and mouse-wheel zoom over the field.
- **Dolly zoom**: turn on **Keep subject size** on a keyframe and, on the way into it, the zoom follows the camera's distance so the subject (the Look at target, or the focus point) keeps its size while the background stretches or squeezes.
- **Attach** the camera to anything that moves: a player, mob, minecart, boat or arrow, or a character you added. Pick it from a list of what is nearby (filter by players, mobs, vehicles or projectiles) or click it in the world. **Turn with it** mounts the camera on it (on by default for vehicles and projectiles); off, the camera only moves with it. **Smooth** evens out bobbing and sudden turns, the same in preview and export. If it disappears (an arrow that hits, a mob that dies), the camera stays where it ended. New keyframes stay on the entity of the keyframe before them.
- Focus and aperture have their own **lens keys**, so focus pulls (from a player to the background, say) blend smoothly, apart from the camera moves.
- **Camera shake** with its own keys: handheld drift, a walking bob, or an impact jolt that dies away (an explosion, a landing). Strength blends between keys so shake fades in and out, and the same timeline always shakes the same way. By default the camera only turns, so it never goes into walls.
- **Colour grading** with its own keys: exposure, contrast, saturation, warmth, tint and vignette; shadows, midtones and highlights colour wheels; and .cube LUT files (put them in `rewatch/luts`). Start from a preset look (Cinematic, Warm, Night, Black & white, Vintage, Vivid). Looks blend between keys, LUTs included, and show live while editing (switch that off with the eye button). Videos always have the grade; 360° videos leave out the vignette.
- The camera path is drawn in the world, coloured by speed, with a camera marker at each keyframe.
- Several timelines (cameras) per recording, each with its own export range.
- Time of day and weather can be changed per timeline.
- Undo and redo, snapping, markers, and right-click menus. Press F1 inside the editor for the main shortcuts.

**Posing players and mobs**

| ![Choosing a ready-made pose](docs/images/features/posing.jpg)<br>Choosing a ready-made pose | ![Another pose for the same moment](docs/images/features/pose-key.jpg)<br>Another pose for the same moment |
| ![Coloured rings turn the chosen body part](docs/images/features/rings.jpg)<br>Coloured rings turn the chosen body part | ![Onion skin: the previous pose in blue, the next one in orange](docs/images/features/onion-skin.jpg)<br>Onion skin: the previous pose in blue, the next one in orange |
| ![The curve of one body part over time](docs/images/features/curve.jpg)<br>The curve of one body part over time | ![Event marks show where each zombie was hit; the purple flags are markers](docs/images/features/event-marks.jpg)<br>Event marks show where each zombie was hit; the purple flags are markers |
|---|---|

- Choose **+ lane → Animate an entity...** and pick a player or mob from the list, or click it in the world. It gets its own rows on the timeline. The recording itself is never changed.
- Twelve ready-made poses: stand, sit, kneel, wave, point, hands up, T-pose, cheer, shrug, and lying on the back, front or side. Mobs without arms and legs like a person's get the standing and lying ones.
- Bend one part at a time: click it in the world and drag its coloured rings, or use the sliders. You can also turn, lean, tip and raise the whole body.
- Every change is saved in a pose key at the playhead, made for you. Poses blend from key to key. **No pose** on a key hands the body back to its recorded movement.
- **Mirror**, **Copy** and **Paste** poses, also from one character to another.
- **Onion skin** shows the previous pose as a blue ghost and the next one as an orange ghost. Ghosts are never in a video.
- **Curve** shows one body part over time, with dots and handles to fine-tune it.
- **Advanced** mode adds exact degrees, easing, size, replacing or adding to the game's own movement, pinning in place and freezing the walk.
- **Clips** are ready-made motions, added as normal pose keys you can change: flinch, fall flat, knocked back, death fall, kneel, get up, sit, sit down, stand up, wave, point, hands up, nod, shake head, look around, jump, clap, cheer and bow. Some need arms and legs.
- Once a player or mob has rows, **event marks** show where it was hurt, hit by an arrow, knocked back, fell or died. Click a mark to go there and pick a clip that fits.
- Hide a recorded player or mob from any moment, and show it again later.
- The head can turn to look at the camera or at another character on the timeline.
- The Ender Dragon can be posed too, neck and tail included.

**Added characters** (called puppets on screen)

| ![A new player puppet](docs/images/features/new-puppet.jpg)<br>A new player puppet | ![An Ender Dragon added behind it](docs/images/features/new-dragon.jpg)<br>An Ender Dragon added behind it |
|---|---|
| ![The recording, and the same shot with added characters](docs/images/features/added-characters.jpg)<br>The recording, and the same shot with added characters |  |

- Choose **+ lane → New puppet...** to add a player or a mob that was not in the recording. Common mobs are in the menu; **Other type...** takes any other entity id.
- Move it with keys on its **Move** lane. It follows a smooth path between them.
- Its legs move to match its speed: it walks when slow and runs when fast. You can also choose always walk, always run, or none.
- **Puppet from here** swaps a recorded player or mob for a puppet that looks the same, from that moment on, so you can change what it does.
- Give a player puppet a skin from a player in the replay, by player name, or from a skin PNG. Set its arm width, name tag and the item in its hand. Mobs can be babies where the game has them.
- Puppets can be posed, given clips and voices, and followed by the camera, like recorded players and mobs.

**Voices and lip sync**

![A voice line, its mouth keys and the Lip sync settings](docs/images/features/lip-sync.jpg)<br>A voice line, its mouth keys and the Lip sync settings

- Choose **+ lane → Voice line (sound file)...** to add a sound file to the **Audio** lane. Drag it to move it.
- WAV and OGG files work as they are. MP3, M4A, AAC, FLAC, Opus, WMA, AIFF, WebM and MP4 need FFmpeg (below).
- Choose who says it, then press **Lip sync**. ReWatch listens to how loud and how dark the voice is, and makes mouth keys that follow it. It does not recognise words. Sliders adjust the result, and every key can be changed by hand.
- The mouth is drawn in pixels on the face, in colours taken from the skin. A small mouth painted on the skin itself is covered while the drawn one shows; beards stay. Shapes: closed, half open, open, round, smile. You can also place mouth keys without a sound, or fill in 1, 2 or 4 seconds of talking.
- Set the volume of each line, and turn on **3D** to hear it from where the speaker is.

**Export** (press X)

| ![The export screen](docs/images/features/export.jpg)<br>The export screen | ![The render queue: several cameras, one after another](docs/images/features/render-queue.jpg)<br>The render queue: several cameras, one after another |
|---|---|
| ![One frame of a 360° video](docs/images/features/video-360.jpg)<br>One frame of a 360° video | |

- MP4 through FFmpeg, or a PNG image sequence.
- Every frame is rendered at an exact moment, however fast or slow the computer is, so motion is even. Each frame waits until the world around the camera has loaded.
- Presets from 720p to 4K, plus vertical, square and 360°. Any size and frame rate.
- GPU encoders (NVIDIA NVENC, AMD AMF, Intel Quick Sync) are found automatically. x264 and x265 also work.
- **Motion blur**: 2 to 16 samples per frame, with an adjustable shutter angle.
- **Sound**: videos get the replay's sounds as the camera hears them. Nearer sounds are louder, and left and right follow the way the camera faces. Slow motion slows sounds down and lowers their pitch; speed-ups raise it. The mix follows the game's volume sliders (blocks, creatures, weather and so on); music is left out. Voice lines are added at their own volume and always at normal speed. Switch all of it off with Sound in the export window. Image sequences get a `sound.wav` beside the frames.
- **Depth of field** is rendered with more samples for the video than in the editor.
- **360° video**: a seamless panorama tagged so YouTube and VR players let viewers look around. It follows the keyframes' position, heading, tilt and roll (zoom, focus and shake do not apply).
- **Render queue**: line up several exports of a recording and render them one after another. **Add to queue** adds the current timeline tab and its export range; **Queue** opens the list, where you can rename, reorder and remove jobs or pick another tab. All jobs use the same size, frame rate, quality and encoder. If one fails, the rest still render, and a summary shows how each one went. The list is kept with the recording.
- While exporting, the window shows the frame being rendered, with progress and time left. Esc cancels; in a queue it also skips the jobs that are left.

## Installing

1. Install [NeoForge](https://neoforged.net/) for Minecraft 1.21.1.
2. Put `rewatch-<version>.jar` in your `mods` folder. It belongs on the client only; servers do not need it.
3. For MP4 export, and for voice lines that are not WAV or OGG, install FFmpeg (below). PNG export works without it.

### FFmpeg

ReWatch does not include FFmpeg; it runs the FFmpeg already on your computer. The export screen shows whether it was found.

| System | Command |
|---|---|
| Windows | `winget install Gyan.FFmpeg` |
| macOS | `brew install ffmpeg` |
| Debian / Ubuntu | `sudo apt install ffmpeg` |
| Fedora | `sudo dnf install ffmpeg` |

ReWatch looks in these places, in order:
- the path set in the config;
- a `rewatch/ffmpeg` folder in the game folder;
- the PATH;
- the usual winget, Scoop, Chocolatey and Homebrew locations.

You can also click **Locate…** on the export screen and choose `ffmpeg` yourself.

## Keys

The keys depend on whether the camera editor is open.

**In a world**

| Key | Action |
|---|---|
| F6 | Start / stop recording |
| F7 | Add a marker |

**In a replay**

| Key | Editor closed | Editor open |
|---|---|---|
| P | Play / pause | Play / pause (or Space) |
| M | Open the camera editor | Close it (or Esc) |
| K | Add a camera keyframe here | Same |
| V | Camera preview on / off | Same |
| ← / → | Step back / forward | Same (with Ctrl: previous / next keyframe) |
| ↑ / ↓ | Faster / slower | Same |
| I / O | Set the export start / end | Same |
| X | Export | Same |
| G | Watch through the player or mob you look at, or stop | Add a colour grade key here |
| Z / C | Roll left / right | – |
| − / = | Zoom in / out (field of view) | – |
| , / . | Focus nearer / farther | – |
| B | Focus on what is in the middle of the view | – |
| R | Reset roll, zoom and focus | – |
| N | Add a marker | – (right-click the timeline instead) |
| L | – | Add a lens key here |
| H | – | Add a shake key here |

To roll, zoom or focus while editing, hold the right mouse button over the world. The "Editor closed" keys work until you let go.

Steps are one tick when paused and five seconds when playing (one second with Shift).

You can change the recording keys and the "Editor closed" keys under Options → Controls → Key Binds → ReWatch. The editor's own keys are fixed.

**Editor shortcuts:**
- Hold the right mouse button over the world to fly (WASD, Space, Shift).
- Delete removes the selection.
- Home / End go to the start / end of the export range.
- Ctrl+Z / Ctrl+Y undo and redo; Ctrl+D copies the selected keyframe to the current time.
- Ctrl+H turns Hold until next on or off for the selected keyframe.
- On the timeline: scroll zooms, Shift+scroll or the middle mouse button pans, and Ctrl+click on a lane adds a key there. Drag the bar under the timeline to scroll. Scroll over the character names to see more rows.
- F zooms the timeline to fit, and F1 lists the main shortcuts.

**Posing with the mouse:**
- Click a body part in the world to choose it, then drag one of its coloured rings to turn it. You can also drag the part itself (with Shift: roll it).
- With a pose key selected, Alt+drag the world to turn the chosen part (with Shift: twist).
- Double-click a slider to reset it. Hold Shift while dragging a slider for fine changes.

## Files

All of ReWatch's files live in the `rewatch` folder inside the game folder.

| Path | What it holds |
|---|---|
| `rewatch/recordings/*.rwr` | Recordings, each a zip with the packets, details and a thumbnail |
| `rewatch/recordings/*.timeline.json` | Your timelines for each recording: cameras, poses, puppets and voice lines (kept apart so editing never rewrites a recording) |
| `rewatch/recordings/*.timeline.json.bak` | A copy of the timeline as it was, kept the first time you add poses, puppets or voice lines to it |
| `rewatch/recordings/*.assets/` | The voice lines (`voices`) and skin files (`skins`) you added to a recording |
| `rewatch/recordings/*.queue.json` | The render queue of a recording |
| `rewatch/recordings/.trash/` | Recordings you deleted in the replay browser, with their files. Empty it yourself to free the space |
| `rewatch/exports/` | Exported videos and image sequences |
| `rewatch/export.json` | The last export settings |
| `rewatch/luts/*.cube` | LUT files for colour grading (Open LUT folder in the grade key's LUT list) |

Rename or delete recordings in the replay browser: it takes everything that belongs to a recording along. To move or back one up by hand, copy its `.rwr` file together with the files and folder that start with the same name.

The settings in `config/rewatch-client.toml` can also be changed in game under Mods → ReWatch → Config. They cover:
- auto-record, for worlds and for servers;
- recording chat;
- leaving out the time a singleplayer game is paused;
- the recording indicator;
- camera speed and smoothing, and whether the camera stops at once;
- how often playback snapshots are taken;
- whether depth of field and the colour grade show while editing;
- simple or advanced posing controls;
- the tips shown the first time the editor opens;
- the FFmpeg path.

## Known limits

**Recording and playback**
- Your own block-breaking cracks are not recorded. Recordings made with earlier builds also miss your own footsteps and the other sounds you made yourself.
- Recordings from one set of mods play best with the same mods. When the mods differ, the replay browser warns you, and packets it cannot read are skipped. A recording made with a mod that adds its own blocks, items or creatures may not open at all without that mod.

**Characters and voices**
- The drawn mouth shows only on players and mobs with a player-like body (zombies, skeletons, piglins and so on), and as the jaw of the Ender Dragon. Villagers, golems, animals and other mobs show no mouth, although the buttons are there.
- The mouth is always drawn at the same place on the face. It cannot be moved to fit a skin.
- Mobs from mods whose models are not built the way the game builds its own can only be moved as a whole, not bent part by part.
- Looking at the camera or at a character does nothing for the Ender Dragon.
- A puppet is there for the whole recording, in the dimension where you added it. It cannot be made to appear or disappear partway.
- Voice lines always play at normal speed. In slow motion or fast-forward the voice no longer matches the mouth, so keep the speed at 1× while someone talks.
- A voice line cannot be trimmed or split in ReWatch. Cut the sound file first.
- **Edits hidden** and **All animation hidden** also apply to exports. The export window and the render queue warn you when one is on.

**Export**
- Sounds that were already playing when an export starts (a long looping sound, for example) are not in the video.
- 360° videos with a shader pack: each of the six views is rendered wider than needed and only its middle is used, which hides the pack's edge darkening (vignette) at the seams. Effects that depend on the whole screen, like lens flares and screen-space reflections, can still differ slightly between neighbouring views; turn them off in the pack's settings if a seam shows.
- The render queue works on the recording that is open. It cannot mix recordings, or use different video settings for each job.

## Works with other mods

Tested with these mods (versions for Minecraft 1.21.1):

- **Create** 6.0.10: machines, moving contraptions and their animations replay and export. For trains, turn on auto-record before you join: in a recording started part-way through a session, trains have no wheels and stand in the wrong place. Minecart couplings and elevator floor names can be missing in such recordings and after jumps on the timeline.
- **Distant Horizons** 3.3.3: replays and videos show the distant terrain Distant Horizons built while you played, for worlds you have visited with it. ReWatch copies that terrain into Distant Horizons' replay folder when a replay starts. Its clouds follow the replay's clock, so they stop when the replay is paused and move the same way in every export.
- **Sodium** 0.8.13: playback, "wait for chunks" and export work.
- **Iris** 1.8.12 with the Complementary Reimagined r5.10 shader pack: shaders show in replays and in normal and 360° videos.

Mods that only change what the client draws usually work too. Mods that send their own data from the server replay as recorded, as long as the same mods are installed when you watch.

## Help and reporting problems

Guides are on the [ReWatch website](https://rewatch.wendify.net). Found a problem or have an idea? See [how to report it](https://rewatch.wendify.net/docs/report).

## Building

Needs JDK 21.

```
./gradlew build          # mod jar in build/libs, runs the tests
./gradlew runClient      # a development client
./gradlew runClient -Pworld="Save name"   # straight into a singleplayer world
./gradlew runServer      # a development server in run/server; then runClient -Pmp joins it
./gradlew runClient -Pcreate -Pdh -Psodium   # with other mods for compatibility testing (-Pshaders: Iris)
```

## License

ReWatch is released under the [MIT license](LICENSE). It contains no code from other replay mods. FFmpeg is a separate program under its own license, which ReWatch runs but does not include.
