# LykMap

[![Build and release](https://github.com/libinvm20/LykMap/actions/workflows/release.yml/badge.svg)](https://github.com/libinvm20/LykMap/actions/workflows/release.yml) · [Download the latest JAR](https://github.com/libinvm20/LykMap/releases/latest)

A server-side, two-dimensional web map for Campfire SMP by LykCloud. Runs in the Minecraft process with no client mod, database, Node.js installation or separate web server.

## Install on the server

Tested with **Minecraft Java Edition 26.4.1**, **Java 25**, **Fabric Loader 0.20.1** and **Fabric API 0.170.1+26.4.1**. Use a dedicated Fabric server. Check the loader version in its startup log.

1. Back up the world and stop the server cleanly. For a first test, a copy of the world works well.
2. Put the `lykmap-<version>.jar` from [Releases](https://github.com/libinvm20/LykMap/releases/latest) in the server's `mods/` directory alongside the matching Fabric API. Only install one copy of each. If building from source, use the JAR in `build/libs/` without the `-sources` suffix.
3. Start the server. Look for `LykMap listening at 127.0.0.1:8100` and run `lykmap status` in the server console.
4. Join the server and explore. Try `/lykmap render` to refresh all currently loaded chunks. Check the local map at [http://127.0.0.1:8100/](http://127.0.0.1:8100/).

Automatic updates sample loaded chunks. For areas explored before installation, try `/lykmap radiusrender overworld 0 0 200`. This reads saved terrain around X 0, Z 0 even when the area is unloaded. LykMap never generates terrain or forces chunks to load. Cached areas stay on disk.

## Automatic textures in 0.4.1

Replace the old LykMap JAR while the server is stopped, then restart. Keep your existing properties and tile cache. Open the map, zoom in and look for **Layers → Resource pack → Auto**. If you disabled **Terrain detail**, switch it on. A new browser needs no local ZIP.

With `autoResourcePack=true`, the server fetches the [26.4.1 template](https://mediafilez.forgecdn.net/files/10393/570/minecraft-default-resource-pack-template-original-26.4.1.zip) from ForgeCDN once in the background. It checks the size and pinned SHA-256 before opening the ZIP. It caches the original under `config/lykmap/`. The website serves a filtered set of block textures, blockstates and block models to map viewers at `/textures/26.4.1.zip`. The repository and JAR contain no pack artwork. If you don't want to fetch or serve these assets, set `autoResourcePack=false` in `config/lykmap.properties` before starting the server.

- **If the server can't download the file**, save the exact ZIP as `config/lykmap/minecraft-default-resource-pack-template-original-26.4.1.zip` and run `/lykmap reload`. Check `/lykmap status` for `textures ready` and refresh the map or use **Retry**. The server rejects any other file at this path.
- **Personal packs** override the server pack. Select **Choose ZIP** for a Java resource pack. **Remember on this device** saves it in IndexedDB. **Remove** restores the automatic pack. Personal ZIPs stay in the browser.
- **Old tiles** use estimated materials where block IDs are missing. With `upgradeTiles=true`, opening a detailed view prioritizes the nearest mapped chunks for repair. Saved chunks must have the current data version. The server reads them as it ticks and replaces estimates with surveyed textures as results arrive. It skips blank chunks, honors pause and TPS protection, and gives manual scans priority. A suspended server resumes this work when it starts ticking again.

To refresh a specific area manually, choose one of these commands.

- Use `/lykmap render` for loaded chunks.
- Stand near a build and run `/lykmap radiusrender 200` to refresh explored terrain within 200 blocks.
- From the console use `lykmap radiusrender overworld 0 0 200`, replacing the two zeroes with the center X and Z. Check progress with `lykmap status`.

**Layers → Terrain detail** controls the close view. At three or more screen pixels per block, the browser uses surface IDs, selected properties, blockstate variants, inherited models and top-facing textures. Logs can show end grain or bark. Biome tint affects grass, leaves and water. Northwest lighting and short shadows follow the height map. Zoom reaches 64 screen pixels per block. Zooming out shows the lightweight one-pixel-per-block overview. Additional pack changes take effect without a server restart or a terrain rescan.

This is a 2D view of one surface per column. Complex shapes, multipart models and transparent blocks are approximations. Animated strips use the first square frame. Interior rooms and terrain under tree canopies stay hidden. Missing textures fall back to the built-in patterns. The website requests the same PNG bytes via a binary `.tile` route with `no-transform` so image proxies leave the surface data intact. The original `.png` endpoint still works.

Use a current browser with `DecompressionStream` and `createImageBitmap`. Standard stored or deflated ZIPs up to 64 MiB are supported, with at most 40,000 entries and 96 MiB of uncompressed block resources. The reader looks under `assets/<namespace>/` for `blockstates/`, `models/block/` and `textures/block/`, optionally inside a single wrapper folder. It reads PNGs up to 512 pixels wide, samples at most 64×64 per face, and limits decoded texture pixels to 24 MiB plus 8 MiB of scaled variants. Unsupported packs can be removed without changing any server data.

## View a remote server

For a private check from a Windows computer, forward the web port over SSH. Replace the SSH port and login with your actual values. Keep the terminal open.

```cmd
ssh -N -L 8100:127.0.0.1:8100 -p 22 USER@YOUR_VPS_HOST
```

Open [http://127.0.0.1:8100/](http://127.0.0.1:8100/) on that computer. On the server itself, `curl -fsS http://127.0.0.1:8100/api/state` returns the current map data.

For a Campfire SMP hostname, use a dedicated subdomain at the root path. If cloudflared shares the same network namespace as Minecraft, keep the default bind address. First configure a [Cloudflare Access self-hosted application](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/) for the hostname and allow the people you want on the map. Then add a [published application route](https://developers.cloudflare.com/tunnel/get-started/) to your tunnel using HTTP and service address `127.0.0.1:8100`. Set `publicUrl=https://map.example.com/` to the real hostname in the configuration and reload.

**Privacy** – Anyone with access to the origin can see the map, markers and any enabled player details, including coordinates, equipment and health. The HTTP service provides read-only access with no built-in login or TLS. Keep it on loopback and use access controls for remote viewing. The public URL is used by the link button and the URL command. It does not restrict access. Protect the entire host, including `/events`, `/api/state` and `/tiles/`. Disable proxy buffering for the event stream and avoid caching dynamic responses.

## Use the map

- Drag or use the arrow keys to pan. Zoom with the mouse wheel, double-click, pinch, or the plus and minus buttons. North is up. Coordinates show the cursor location or the view center.
- Press the coordinate readout to copy the center X and Z. Right-click on the map to copy a specific block. On touch screens, pan to the location first.
- Press the link icon to copy a view with its dimension, center and zoom. For example, `#world=nether&x=-25&z=10&zoom=4` opens the Nether at X −25, Z 10. Links use `publicUrl` or the current map address and exclude query parameters. The offline preview copies just the location fragment.
- The clock shows Overworld time in 24-hour format with clear skies, rain or thunder. The same Overworld report remains visible while viewing other dimensions.
- Use the top dimension selector to open the Overworld, Nether or End. The house button returns to world spawn.
- Search players or markers. Select a row to center once. Use the target icon or select a player on the map to follow them across dimensions. Drag, press Escape, or close the follow bar to stop.
- The player list shows health points, maximum health, armor points and the main-hand item when enabled. Hover over a player row for the full item name. The mobile list starts collapsed.
- Open Layers to toggle players, markers, the world border and the 16-block chunk grid. A dashed cyan line follows the current dimension’s border and shades terrain outside it. The default border can be far beyond the visible map.
- The standalone preview contains generated example terrain and simulated players. The mod contains no sample player data or synthetic terrain.

## Commands

Use a leading slash in chat. Omit it in the server console. All operations except `url` require Minecraft's administrator command permission.

| Command | Result |
| --- | --- |
| `/lykmap status` | Shows state, loaded and queued chunks, samples, PNG writes, I/O errors and radius progress. |
| `/lykmap render` | Schedules one pass over the currently loaded chunks, respecting pause and load limits. |
| `/lykmap radiusrender <radius>` | Maps a circle around your position, in blocks. |
| `/lykmap radiusrender <x> <z> <radius>` | Uses your current dimension, normally the Overworld from the server console. |
| `/lykmap radiusrender <dimension> <x> <z> <radius>` | Uses `overworld`, `nether` or `end`. For example, `/lykmap radiusrender nether -64 80 100`. |
| `/lykmap cancelrender` | Stops the radius scan. Already queued samples and normal live rendering continue. |
| `/lykmap pause` | Pauses new terrain sampling. Already queued PNG work finishes and the website stays up. |
| `/lykmap resume` | Resumes sampling when the tick budget allows. |
| `/lykmap reload` | Reads settings, custom markers and branding images. Invalid settings leave a running map intact. |
| `/lykmap stop` | Stops HTTP and drains the tile worker. Keeps cached PNGs. |
| `/lykmap start` | Reads the configuration and starts the map again. |
| `/lykmap url` | Shows the configured public URL or the local URL. |

### Radius rendering

The radius is an integer from 1 to 2,048 blocks. One job runs at a time. The scan includes entire chunks that intersect the circle, so the edge may extend a few blocks beyond it. Live chunks go through the normal queue. For unloaded terrain, the scan reads one chunk at a time through Minecraft’s region storage and decodes detached terrain data on the tile worker. Missing, unfinished and older-format chunks are skipped. Exploring older terrain in-game lets Minecraft upgrade it normally. The scan respects pause and TPS protection and needs the server to be ticking. A large job can take a long time.

Use `/lykmap status` to see checked, live queued, saved, skipped and error counts. Saved counts refer to accepted samples. PNG writes finish separately and unchanged tiles are skipped. Restarting the mod or the server ends the scan.

## Configuration

The first startup creates `config/lykmap.properties` in UTF-8. Use a unique property name per marker. Marker positions use block coordinates in the indicated dimension.

```properties
bind=127.0.0.1
port=8100
publicUrl=
title=Campfire SMP
autoStart=true
autoResourcePack=true
upgradeTiles=true
showPlayers=true
showSkins=true
showHealth=true
showArmor=true
showHeldItem=true
chunksPerTick=2
pauseAboveMspt=45
# marker.market=overworld,120,-45,Market
# marker.hub=nether,0,0,Portal hub
# marker.gateway=end,20,-8,End gateway
```

- Set `autoStart=false` to start manually on future boots. Changes to this setting take effect next boot. If the map is already stopped use `/lykmap start`.
- Set `showPlayers=false` to omit the player list and positions from all responses. Spectators and invisible players are skipped. Third-party vanish integrations have not been tested.
- Player details default to visible, including on upgrades from 0.1.0. Existing properties files are preserved. Add `showHealth=false`, `showArmor=false` or `showHeldItem=false` to omit those fields from the map and live API. Run `/lykmap reload` to apply changes.
- With `showSkins=true`, the browser loads the face and hat from the player's profile texture on `textures.minecraft.net`. It contacts that host directly. Offline profiles or missing textures get a generated pixel face. Set the option to false to avoid texture requests.
- `chunksPerTick` accepts 1 to 8. For a busy server, start at 1. `pauseAboveMspt` accepts 10 to 50 milliseconds. Sampling pauses at the threshold and resumes below the threshold minus 5 ms.
- The live stream has 32 viewer slots. It publishes approximately once a second while the server ticks. If Minecraft suspends ticks while empty the HTTP server still serves cached terrain.
- Cache files live below `<world>/lykmap/tiles/{overworld,nether,end}/`. Disk use grows with exploration. To reset the map, stop the mod and move its tiles directory aside, then start it again. Keep the world region files intact.

### Server logo and favicon

Place optional PNGs in `config/lykmap/`. Use square images up to 2,048 pixels per side and 1 MiB each. Run `/lykmap reload` to update open maps.

| Image | File | Fallback |
| --- | --- | --- |
| Header logo | `config/lykmap/logo.png` | Server’s `server-icon.png`, then the built-in LykMap logo |
| Browser tab icon | `config/lykmap/favicon.png` | Current header logo |

## Rendering and performance

Fabric chunk lifecycle events track which chunks are safe to read. One mixin listens to successful block changes and adds affected loaded chunks to a deduplicated queue. The server thread samples one color and elevation per column using chunk-local heightmaps, biome data and map colors. It checks a 1.5 ms scheduling budget between chunks. One expensive chunk can take longer. The Nether view skips the roof and samples the first surface below an opening from Y 120. Some enclosed columns can remain blank. Grass and foliage use biome palettes, biome overrides and grass modifiers. Several tree species have fixed leaf tints. Other biomes use a climate estimate. Water uses biome color and depth. Overview colors come from the world data independently of any resource pack. Run `/lykmap render` or a radius scan to refresh previously cached colors.

One worker consumes up to 128 queued snapshots. It shades pixels, keeps up to 32 decoded 256-by-256 tiles, batches writes and skips unchanged images. Each overview pixel represents one block. A compressed private PNG chunk (`lyMD`, version 1) stores a material byte and two bytes of surface height per column in three planes. A second optional chunk (`lyBS`, version 1) stores low and high index bytes in two planes followed by a newline-separated UTF-8 palette of at most 2,047 surface block states. Index zero indicates missing state data. The tile records only block IDs and appearance properties. No sign text, inventories or block entity data are stored. With compressed object references, the 32-tile cache uses about 6 MiB for material and height planes and another 8 MiB for state references. On-disk size varies with terrain. PNGs are published by file replacement. The HTTP server uses Java's built-in HTTP implementation and server-sent events. Browser clients request visible tiles and refresh changed tiles. No external map library is needed.

The browser builds 32×32-block patches on demand and caches up to 28 MiB of texture pixels. It uses smaller textures at intermediate zoom and reads neighboring tiles for edge lighting. Full-resolution textures never need to be stored by the server. The map still uses one tile request per visible PNG.

The additional-memory goal of under 100 MB has not been benchmarked on a populated SMP. An isolated test JVM heap limit is not a measurement of the mod's footprint. For production testing monitor server tick time, process memory, disk space and the queue with a representative player load.

## GitHub Actions

Pull requests and pushes to `main` run the Java 25 build and tests. The workflow checks the packaged mod metadata and web resources, then saves the installable JAR and its SHA-256 checksum as workflow artifacts for 14 days.

On `main`, a successful build publishes a GitHub Release tagged `v<mod_version>` for each new version in `gradle.properties`. For the next release, change `mod_version` to a new three-part version such as `0.4.2` and merge or push to `main`. Existing releases stay unchanged. You can retry from **Actions → Build and release LykMap → Run workflow** on `main`. Only the release job gets repository write access. It uses the built-in GitHub token.

## Build and test

Use a JDK 25 installation. The supplied wrapper downloads Gradle 9.8.0 and the build uses Fabric Loom 1.19.7. First build requires network access to the Gradle, Minecraft, Fabric and Maven repositories.

```sh
./gradlew clean build
```

On Windows, run `gradlew.bat clean build`. The JUnit suite covers configuration, player visibility settings, radius selection, biome palettes, material selection, old tile upgrades, surface metadata, branding, throttle hysteresis, texture validation, tile updates, cache persistence, HTTP routes and live events. Run `./gradlew test` for the suite alone. For a local development server, use `./gradlew runServer` and follow Minecraft's EULA prompt if you agree. The optional command `python tools/preview.py` assembles an offline preview from the same web files.

For an optional browser check, install Python Playwright and its Chromium browser, then run `python tools/test_pack.py`. This creates a small synthetic pack and a sample palette, checks stored and deflated entries, verifies rotated pixel values and exercises the reset and error paths. It needs no Minecraft files.

Local tests used a temporary Fabric world for block edits, tile refresh, cache reuse, custom marker reload, radius rendering in all three dimensions, pause, resume and cancellation. Browser tests checked the border layer, weather changes, clipboard controls and shared views. Resource-pack tests used a flat platform on a local Fabric server to compare rendered oak and spruce planks, upright and horizontal oak logs, bricks and stone against the matching 26.4.1 PNG pixels. The tests also checked tinted grass, saved selections, invalid ZIPs, reset and the mobile preview. A temporary Minecraft test player verified the health, armor and item fields and their visibility settings. An authenticated player session and a production tunnel were not tested.
