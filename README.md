# Shutterbug

A client-only Fabric mod for Minecraft 26.4 that turns screenshots into a full toolkit: a gallery, viewer and editor,
uploads, high-res screenshots and 360° panoramas, automatic screenshots, and a photo mode with a free camera.
Nothing is needed on the server, so it works in singleplayer and on any server.

## Requirements

- Minecraft 26.4 (a build for 26.3 is kept as well)
- Fabric Loader 0.20.1 or newer
- [Fabric API](https://modrinth.com/mod/fabric-api)
- Java 25
- Optional: [Mod Menu](https://modrinth.com/mod/modmenu), for a config button in the mod list

## Installing

Put the mod's jar and Fabric API into the `mods` folder of your Fabric 26.4 instance. The settings open from the
gallery's Settings button, Mod Menu's config button, or `/shutterbug config`.

## Features

### Gallery, viewer and editor

- **Gallery (G)**: every screenshot as thumbnails, loaded in the background, so it opens instantly even with
  thousands of files. Folders, favorites, sorting, grouping by day, and a search that also looks through each
  screenshot's saved details (world, biome, coordinates...). A type filter shows only photo mode shots, high-res
  shots, panoramas, advancements, deaths or events.
- **Compare**: select two screenshots and compare them with a divider you drag across, or side by side. Good for
  build progress shot from the same photo mode preset.
- **Deleting** sends screenshots to the Recycle Bin (Trash on macOS and Linux), where they can be restored; a
  setting deletes them for good instead.
- **Viewer**: zoom, pan, previous/next, favorites, an Info panel with every saved detail, and **Copy /tp** to get
  back to where a screenshot was taken. Panoramas open in a 360° view, and can become the title screen background.
- **Editor**: crop, draw, rectangles, circles, arrows, text and blur, plus brightness, contrast, saturation, warmth
  and vignette, with presets like Vivid, Golden and B&W to start from, and your own saved presets. Save over the
  original or as a copy.

### Taking screenshots

- **F2** as usual, with options to leave the HUD or the hand out.
- **Clean screenshots (F8)**: never the HUD, hand or block outline.
- **High-res screenshots (F9)**: any size your graphics card can render, up to 16384 × 16384, with optional
  smoothing.
- **Panoramas (F10)**: a full 360° picture, also as the six images the title screen uses.
- **Chat screenshots (F12)**: the Screenshot Chat key, or a button in the open chat window, saves a picture of
  just the chat messages, cropped to the chat box, on a see-through background without the world behind it (works
  with chat mods that move or resize the chat). The button can go in another corner, or be hidden.
- **Tooltip screenshots (F12)**: the same key in an inventory, chest or any screen with a tooltip saves a picture
  of just that tooltip, cut out with see-through corners and named after the item (works with tooltip mods like
  Legendary Tooltips). It can be saved 2, 3 or 4 times bigger for sharing.
- A shutter sound once each one is saved, as its preview comes up (or a film camera, a soft shutter, a paper sound,
  or none), made from the game's own sounds, at the volume of the Interface slider in Music & Sounds.
- After each one: a chat message with Copy, Delete, View, Edit, Folder and Upload links, a small preview, and
  optionally the picture on the clipboard.
- Screenshots are sorted into a folder per world or server, and can go to a custom folder.

### Automatic screenshots

The mod can take a screenshot by itself, only in the worlds and servers you choose:

- **Advancements**, filtered by rarity (normal, goal, challenge).
- **Deaths**, filtered by kind of death, with or without the death screen.
- **Events**: a new dimension, a new biome, a boss defeated, or a raid won.

Each has its own delay and filters, set for every world or per world.

### Screenshot details

Each screenshot can store where and when it was taken inside the PNG: date, world or server, dimension,
coordinates, facing, biome, in-game day and time, weather, game mode and more. Every detail can be switched off,
globally or per world or server, and uploads can strip them first.

### Uploads

One click uploads a screenshot and copies the link. Hosts: Catbox (the default, no account needed), Litterbox
(expires after 1 to 72 hours), ImgBB and Imgur. ImgBB and Imgur need your own free API key or Client ID; no shared
key is built in. Nothing is uploaded unless you ask for it.

### Photo mode (F7)

The camera leaves your player, so you can fly it anywhere and frame the shot. The HUD and hand are hidden, and
every screenshot comes from the photo camera.

- **Views**: perspective (2° to 150° field of view), orthographic (2 to 1024 blocks wide), and an isometric angle.
- **Tilt**, flying **speed**, and the mouse wheel for zoom (Alt + wheel tilts).
- **Camera**: fly freely, **orbit** a block or yourself, or have the camera **face you** as you move.
- **Move yourself (Z)**: walk into the shot while the camera stays put. **Lock (C)**: nothing nudges a lined-up
  camera.
- **Presets**: save photo mode under a name and load it later: the camera's position (in one place or relative
  to you), the view, zoom, tilt, time, weather, scene and frame, or only the parts you choose.
- **Time of day** and **weather**, on your screen only.
- **Scene**: brightness (up to full bright), fog, clouds, name tags, freezing the world (singleplayer), and
  leaving yourself, players, mobs or items out of the picture.
- **Frame**: 16:9, 3:2, 4:3, square, 4:5, 9:16 or 21:9. Screenshots are cropped to it. A **grid** (thirds, golden
  ratio, center) fits inside the frame.
- **Timer**: 3, 5 or 10 seconds before the shot.

Time, weather, brightness and fog only change what you see: nothing is sent to the server, and other players see
nothing. Photo mode moves only your own camera, but some servers don't allow free-camera mods, so check the rules of
the servers you play on.

## Keys

All keys can be changed in Controls, under "Shutterbug".

| Key | What it does |
|---|---|
| G | Open the gallery (also on the title screen and pause menu) |
| F8 | Clean screenshot |
| F9 | High-res screenshot |
| F10 | Panorama |
| F7 | Photo mode on and off |
| Z | In photo mode: move the camera or yourself |
| C | In photo mode: lock the camera |
| F12 | Screenshot just the chat (opens the chat first when it is closed), or the tooltip in an inventory |

`/shutterbug` opens the gallery. `/shutterbug config`, `capture`, `deaths`, `events`, `upload`, `folder` and
`metadata` open those settings, and `/shutterbug highres`, `panorama`, `clean` and `photo` do what they say.

## Compatibility

Tested with a pack of about 150 mods, including Sodium, Sodium Extra, Iris, EntityCulling, Freelook, Tweakeroo,
Axiom, Better Clouds, Controlify, Gamma Utils and BadOptimizations. The mod adds to the game's code instead of
replacing it, so mods that change the same places keep working.

- Freecam and Tweakeroo's free camera have to be off before photo mode starts.
- Shader packs may not draw orthographic views correctly, and draw their own fog.

## Building

```
./gradlew build
```

The jar ends up in `build/libs`. `./gradlew runClient` starts a development client with Mod Menu.

## License

[MIT](LICENSE): use, change and share it freely, as long as the copyright notice and license stay with it.

## How it was made

This mod was written with AI (Claude), directed, designed and tested by its author.
