# ReWatch

Record your Minecraft sessions. Fly a camera through them along a keyframed path, then export the result as a video.

ReWatch is a client-side mod for **Minecraft 1.21.1** on **NeoForge 21.1.251 or newer**. It records what the server sends you, so it works in singleplayer and on any server, with no server-side install.

## Features

**Recording**
- Press F6 to start or stop recording at any time, including partway through a session. The world around you is captured at that moment, so the recording starts complete.
- Auto-record can start on joining a world or a server (off by default).
- Press F7 to drop a marker; markers show on the timeline later.
- Chat is recorded, and can be left out of an export.
- Recordings are crash-safe. A recording cut short by a crash is recovered the next time you open the replay browser.

**Playback**
- Open the replay browser from the title screen. It shows thumbnails, search, rename and delete.
- Play, pause and change speed from 0.05× to 16×.
- Seek anywhere, also while paused: carts, mobs, text and even smoke are as they were at that moment. Snapshots taken during playback make going back fast.
- Fly a free camera, tilt it (roll), zoom it (field of view), or watch through any player's or mob's eyes.
- **Depth of field** like a real lens: set the focus distance and f-stop, click anything to focus on it, keep a player or mob in focus as it moves, or autofocus on the middle of the picture. Zooming in blurs more, as on a real camera. Open the lens panel with the ◎ button.

**Camera editor** (press M)
- One timeline holds everything. Camera keyframes sit on the replay's own time, so there are no separate time keyframes to line up.
- Lanes for the camera, lens, shake, grade, speed and markers. Lens, shake and grade lanes appear once used, or add one with **+ lane**. The shape of each key shows its easing (round: smooth, square: hold, diamond: the rest), and each lane draws what it does: focus distance, shake strength, speed.
- Easing per keyframe: smooth (flows through), linear, ease in, out and in-out (sine, quad, cubic, expo), back, elastic, bounce, hold (a cut), or a custom curve you shape with two handles.
- Smooth curved paths or straight lines, with an "even speed" option for constant camera speed.
- A **speed track** with its own keys for slow motion, speed ramps and fast-forward.
- **Look at** a player, mob or spot, and an **orbit** button that circles it.
- **Zoom in millimetres**, like a real lens (full frame: 14–24 mm wide, 50 mm natural, 85–135 mm close-up), with the field of view beside it, one-click lens buttons and mouse-wheel zoom over the field.
- **Dolly zoom**: turn on **Keep subject size** on a keyframe and, on the way into it, the zoom follows the camera's distance so the subject (the Look at target, or the focus point) keeps its size while the background stretches or squeezes.
- **Attach** the camera to anything that moves: a player, mob, minecart, boat or arrow. Pick it from a list of what is nearby (filter by players, mobs, vehicles or projectiles) or click it in the world. **Turn with it** mounts the camera on it (on by default for vehicles and projectiles); off, the camera only moves with it. **Smooth** evens out bobbing and sudden turns, the same in preview and export. If it disappears (an arrow that hits, a mob that dies), the camera stays where it ended. New keyframes stay on the entity of the keyframe before them.
- Focus and aperture have their own **lens keys**, so focus pulls (from a player to the background, say) blend smoothly, apart from the camera moves.
- **Camera shake** with its own keys: handheld drift, a walking bob, or an impact jolt that dies away (an explosion, a landing). Strength blends between keys so shake fades in and out, and the same timeline always shakes the same way. By default the camera only turns, so it never goes into walls.
- **Colour grading** with its own keys: exposure, contrast, saturation, warmth, tint and vignette; shadows, midtones and highlights colour wheels; and .cube LUT files (put them in `rewatch/luts`). Start from a preset look (Cinematic, Warm, Night, Black & white, Vintage, Vivid). Looks blend between keys, LUTs included, and show live while editing (switch that off with the eye button). Videos always have the grade; 360° videos leave out the vignette.
- The camera path is drawn in the world, coloured by speed, with a camera marker at each keyframe.
- Several timelines (cameras) per recording, each with its own export range.
- Time of day and weather can be changed per timeline.
- Undo and redo, snapping, markers, and right-click menus. Press F1 inside the editor for all shortcuts.

**Export** (press X)
- MP4 through FFmpeg, or a PNG image sequence.
- Every frame is rendered at an exact moment, however fast or slow the computer is, so motion is even. Each frame waits until the world around the camera has loaded.
- Presets from 720p to 4K, plus vertical and square. Any size and frame rate.
- GPU encoders (NVIDIA NVENC, AMD AMF, Intel Quick Sync) are found automatically. x264 and x265 also work.
- **Motion blur**: 2 to 16 samples per frame, with an adjustable shutter angle.
- **Sound**: videos get the replay's sounds as the camera hears them. Nearer sounds are louder, and left and right follow the way the camera faces. Slow motion slows sounds down and lowers their pitch; speed-ups raise it. The mix follows the game's volume sliders (blocks, creatures, weather and so on); music is left out. Switch it off with Sound in the export window. Image sequences get a `sound.wav` beside the frames.
- **Depth of field** is rendered with more samples for the video than in the editor.
- **360° video**: a seamless panorama tagged so YouTube and VR players let viewers look around. It follows the keyframes' position, heading, tilt and roll (zoom, focus and shake do not apply).
- While exporting, the window shows the frame being rendered, with progress and time left. Esc cancels.

## Installing

1. Install [NeoForge](https://neoforged.net/) for Minecraft 1.21.1.
2. Put `rewatch-<version>.jar` in your `mods` folder. It belongs on the client only; servers do not need it.
3. For MP4 export, install FFmpeg (below). PNG export works without it.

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
- On the timeline: scroll zooms, Shift+scroll or the middle mouse button pans, and Ctrl+click on a lane adds a key there. Drag the bar under the timeline to scroll.
- F zooms the timeline to fit, and F1 lists the main shortcuts.

## Files

All of ReWatch's files live in the `rewatch` folder inside the game folder.

| Path | What it holds |
|---|---|
| `rewatch/recordings/*.rwr` | Recordings, each a zip with the packets, details and a thumbnail |
| `rewatch/recordings/*.timeline.json` | Your camera timelines for each recording (kept apart so editing never rewrites a recording) |
| `rewatch/exports/` | Exported videos and image sequences |
| `rewatch/export.json` | The last export settings |
| `rewatch/luts/*.cube` | LUT files for colour grading (Open LUT folder in the grade key's LUT list) |

The settings in `config/rewatch-client.toml` can also be changed in game under Mods → ReWatch → Config. They cover:
- auto-record;
- recording chat;
- camera speed and smoothing;
- how often playback snapshots are taken;
- whether the colour grade shows while editing;
- the FFmpeg path.

## Known limits

- Your own block-breaking cracks are not recorded. Recordings made with earlier builds also miss your own footsteps and the other sounds you made yourself.
- Sounds that were already playing when an export starts (a long looping sound, for example) are not in the video.
- Recordings from one set of mods play best with the same mods. When the mods differ, the replay browser warns you, and packets it cannot read are skipped.
- 360° videos with a shader pack: each of the six views is rendered wider than needed and only its middle is used, which hides the pack's edge darkening (vignette) at the seams. Effects that depend on the whole screen, like lens flares and screen-space reflections, can still differ slightly between neighbouring views; turn them off in the pack's settings if a seam shows.

## Works with other mods

Tested with these mods (versions for Minecraft 1.21.1):

- **Create** 6.0.10: machines, moving contraptions and their animations replay and export, including recordings started part-way through a session.
- **Distant Horizons** 3.3.3: replays and videos show the distant terrain Distant Horizons built while you played, for worlds you have visited with it. ReWatch copies that terrain into Distant Horizons' replay folder when a replay starts. Its clouds follow the replay's clock, so they stop when the replay is paused and move the same way in every export.
- **Sodium** 0.8.13: playback, "wait for chunks" and export work.
- **Iris** 1.8.12 with the Complementary Reimagined r5.10 shader pack: shaders show in replays and in normal and 360° videos.

Mods that only change what the client draws usually work too. Mods that send their own data from the server replay as recorded, as long as the same mods are installed when you watch.

## Building

Needs JDK 21.

```
./gradlew build          # mod jar in build/libs, runs the tests
./gradlew runClient      # a development client
./gradlew runClient -Pworld="Save name"   # straight into a singleplayer world
./gradlew runServer      # a development server in run/server; then runClient -Pmp joins it
./gradlew runClient -Pcreate -Pdh -Psodium   # with other mods for compatibility testing (-Pshaders: Iris)
```

## Licence

ReWatch is released under the [MIT licence](LICENSE). It contains no code from other replay mods. FFmpeg is a separate program under its own licence, which ReWatch runs but does not include.
