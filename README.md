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

## Upgrading to 0.6.2

**Check player visibility before restarting.** New installations and omitted player settings default to private. An existing `showPlayers=true` still publishes live positions, including when it came from the 0.6.0 template. For a public terrain map set `showPlayers=false` in `config/lykmap.properties`. Existing files are preserved. Startup and reload log a warning when live positions are enabled.

Use a clean public map address in `publicUrl`. The web viewer and `/lykmap url` both omit query strings and fragments. The command is available to all players. If you previously included credentials in a URL, remove and replace them.

## Server-rendered textures in 0.6.2

Replace the old LykMap JAR while the server is stopped, then restart and refresh the map page. Keep the existing properties file and world cache. New settings have defaults even if they are missing from an older configuration. Run `/lykmap status` and look for `textures ready`. Turn on **Layers → Terrain detail** and zoom in. The number next to that switch shows the server's maximum texture resolution.

The server reads one resource pack for all viewers. It sends finished 256×256 PNGs for visible terrain. The website no longer downloads a ZIP, reads block IDs or stores a personal pack. Any previous browser selection is ignored. The repository and release JAR contain no pack artwork.

- **Default pack**. With `texturePack=default` and `autoResourcePack=true`, LykMap uses the [26.4.1 template](https://mediafilez.forgecdn.net/files/10393/570/minecraft-default-resource-pack-template-original-26.4.1.zip). If the ZIP is missing, the server fetches it in the background. LykMap checks the size and pinned SHA-256 and caches it in `config/lykmap/`. If the download fails, put the exact ZIP at `config/lykmap/minecraft-default-resource-pack-template-original-26.4.1.zip` and run `/lykmap reload`. With the default pack selected, `autoResourcePack=false` switches to the overview.
- **Custom pack**. Put a Java resource pack at `config/lykmap/campfire.zip`, set `texturePack=campfire.zip` and run `/lykmap reload`. A named pack is local only and works with automatic downloads disabled. Switching packs refreshes close views without a world rescan. Use a complete pack for best coverage. Missing faces use the sampled surface color.
- **Upgrading from earlier versions**. Leave `upgradeTiles=true` enabled. When you zoom in, LykMap reads previously mapped chunks in older tiles to recover missing block properties, lower layers and biome colors. While the server is ticking, the new samples replace the old data in the background. This can take time. Back up the map before downgrading because older readers do not support the new layer format.
- **Manual refresh**. For the forest near X 53, Z 765, run `/lykmap radiusrender overworld 53 765 24`. For the bridge and farm, use `/lykmap radiusrender overworld 338 960 32`. Run one scan at a time and check `/lykmap status`. The scan skips earlier Minecraft data versions. Use `/lykmap render` for just the currently loaded chunks.

### What close zoom shows

- The server projects the block model from above. It uses the texture rectangle of each visible face, model rotations and height. A standard lantern covers a centered 6×6 area with a 4×4 cap at 16 pixels per block. Only its top is visible from above.
- Leaf litter, wildflowers and pink petals use their direction and amount. Gaps reveal the actual ground below. At the one-pixel overview level, the map blends the ground with an estimate of coverage. At close zoom, the pack supplies each model's texture and transparency. Grass and leaves multiply their texture colors by the biome tint, and leaf litter uses the dry foliage color.
- Vertical vine, lichen and similar attachments are drawn along their supporting edges. Hanging signs support both single-axis and multi-axis model rotations.
- Candles use their count, color and lit state. Vanilla ladders have only vertical faces, so a thin textured edge represents the ladder against its support. Custom ladders with visible top faces use their model geometry.
- Fences, walls and panes combine the matching post and directional rail models. Connections follow Minecraft's block states. Diagonally touching posts stay separate unless Minecraft connects them.
- The renderer combines up to four visible layers within eight blocks of the top. This shows the actual floor around posts and through clear or stained glass. Shallow water blends with its bed when `transparentWater=true`. Deeper water retains its depth tint. The scan stops at a solid floor or canopy.
- Wheat and other upright plants have no horizontal face. The map uses the pack's leaf and flower colors to draw overhead clusters. Crop coverage increases with age and the gaps show the surveyed soil. These shapes are approximations. Animated textures use their first square frame.

This is a 2D projection. Block entities, arbitrary custom model loaders, shapes extending into adjacent columns and some complex multipart combinations can look different from the game. Older or missing lower surfaces use a fallback color until surveyed.

Custom packs support one optional wrapper directory followed by `assets/<namespace>/` with `blockstates/`, `models/block/` and `textures/block/`. Limits are 32 MiB compressed, 24 MiB expanded across the archive, 40,000 entries, 128 KiB per model or blockstate, 2 MiB per other file, and 512 pixels across each block texture. If a pack fails to load, the overview stays available. Check the server log and run `/lykmap reload` after correcting the file.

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
| `/lykmap status` | Shows state, loaded and queued chunks, samples, PNG writes, I/O errors, pack status, detail renders, cache hits, cache size and scan progress. |
| `/lykmap render` | Schedules one pass over the currently loaded chunks, respecting pause and load limits. |
| `/lykmap radiusrender <radius>` | Maps a circle around your position, in blocks. |
| `/lykmap radiusrender <x> <z> <radius>` | Uses your current dimension, normally the Overworld from the server console. |
| `/lykmap radiusrender <dimension> <x> <z> <radius>` | Uses `overworld`, `nether` or `end`. For example, `/lykmap radiusrender nether -64 80 100`. |
| `/lykmap cancelrender` | Stops the radius scan. Already queued samples and normal live rendering continue. |
| `/lykmap pause` | Pauses new terrain sampling and uncached detail renders. Cached images and player updates remain available. |
| `/lykmap resume` | Resumes sampling when the tick budget allows. |
| `/lykmap reload` | Reads settings, the selected pack, custom markers and branding images. Invalid settings leave a running map intact. |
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
renderMode=server
texturePack=default
pixelsPerBlock=16
generateZoomLevels=true
maxTileCacheMB=2048
biomeTint=true
terrainShading=true
ambientOcclusion=true
transparentWater=true
autoResourcePack=true
upgradeTiles=true
showPlayers=false
showSkins=false
showHealth=false
showArmor=false
showHeldItem=false
chunksPerTick=2
pauseAboveMspt=45
# marker.market=overworld,120,-45,Market
# marker.hub=nether,0,0,Portal hub
# marker.gateway=end,20,-8,End gateway
```

- Use `renderMode=overview` or `pixelsPerBlock=1` for the one-pixel overview alone. In server mode, choose 2, 4, 8 or 16 pixels per block for maximum detail. With `generateZoomLevels=false`, the browser uses the overview until it can show the highest configured level. Zoom reaches 64 screen pixels per block.
- The shared PNG cache uses up to `maxTileCacheMB` MiB and 32,768 files under `<world>/lykmap/rendered/`. Set the limit to 0 to clear generated detail images and turn off disk caching for them. Exploration data in `<world>/lykmap/tiles/` is separate and stays intact. Changing the budget preserves valid tiles that fit. Damaged detail PNGs with failed integrity checks are discarded and rendered again on demand.
- Set `autoStart=false` to start manually on future boots. Changes to this setting take effect next boot. If the map is already stopped use `/lykmap start`.
- Set `showPlayers=false` to omit the player list and positions from all responses. Spectators and invisible players are skipped. Third-party vanish integrations have not been tested.
- To share positions, enable `showPlayers=true` only when all viewers should see player names, dimension and coordinates. Opt into any extra details with `showHealth=true`, `showArmor=true`, `showHeldItem=true` and `showSkins=true`. Run `/lykmap reload` to apply changes. The browser layer switch affects pins only.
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

Fabric chunk lifecycle events track which chunks are safe to read. One mixin listens to successful block changes and adds affected loaded chunks to a deduplicated queue. The server thread samples the top and any visible lower layers in each column using chunk-local heightmaps, biome data and map colors. It checks a 1.5 ms scheduling budget between chunks. One expensive chunk can take longer. The Nether view skips the roof and samples the first surface below an opening from Y 120. Some enclosed columns can remain blank. Grass and foliage use biome palettes, biome overrides and grass modifiers. Several tree species have fixed leaf tints. Other biomes use a climate estimate. Water uses biome color and depth. Overview colors come from the world data independently of any resource pack. Run `/lykmap render` or a radius scan to refresh previously cached colors.

One worker consumes up to 128 queued snapshots. It shades pixels, keeps up to 32 decoded 256-by-256 tiles, batches writes and skips unchanged images. Each overview pixel represents one block. A compressed private PNG chunk (`lyMD`, version 1) stores a material byte and two bytes of surface height per column in three planes. A second optional chunk (`lyBS`, version 1) stores low and high index bytes in two planes followed by a newline-separated UTF-8 palette of at most 2,047 surface block states. Index zero indicates missing state data. A third private chunk (`lyLS`, version 2) records a sparse list of lower surfaces, the original surface tint and which chunks still need upgrading. The web server skips all three metadata chunks when streaming the overview. Each saved block state includes its ID and properties, up to 192 characters. No sign text, inventories or block entity data are stored. With compressed object references, the 32-tile cache uses about 6 MiB for material and height planes and another 8 MiB for top state references. Each tile with extra layers also needs a 256 KiB reference array and variable space for its shared layer records. On-disk size varies with terrain. PNGs are published by file replacement. The HTTP server uses Java's built-in HTTP implementation and server-sent events. Browser clients request visible tiles and refresh changed tiles. No external map library is needed.

The browser first displays the overview, stripped of the private metadata. At close zoom it requests only the visible images at a suitable resolution. A full-detail tile covers 16×16 blocks, exactly one chunk at the default 16 pixels per block. On a cache miss, the same tile worker paints the PNG from saved surface data. It reads a four-block margin for lighting, including across tile edges. The cache key includes the selected pack, settings, source columns and that margin. Unrelated edits leave the cached image reusable. A radius scan updates source data, and detailed PNGs are generated when viewed.

Concurrent requests for the same tile share the work. Up to 12 detail requests can be queued at once. If rendering is busy, paused or throttled, the map can display cached images and retry missing tiles. An unchanged PNG can be revalidated with its ETag. The browser keeps the last complete image while an update is pending.

The additional-memory goal of under 100 MB has not been benchmarked on a populated SMP. An isolated test JVM heap limit is not a measurement of the mod's footprint. For production testing monitor server tick time, process memory, disk space and the queue with a representative player load.

## GitHub Actions

Pull requests and pushes to `main` run the Java 25 build, JUnit tests and the mobile and desktop browser checks. The workflow checks the packaged mod metadata and web resources, then saves the installable JAR and its SHA-256 checksum as workflow artifacts for 14 days.

On `main`, a successful build publishes a GitHub Release tagged `v<mod_version>` for each new version in `gradle.properties`. For the next release, change `mod_version` to a new three-part version such as `0.6.3` and merge or push to `main`. Existing releases stay unchanged. You can retry from **Actions → Build and release LykMap → Run workflow** on `main`. Only the release job gets repository write access. It uses the built-in GitHub token.

## Build and test

Use a JDK 25 installation. The supplied wrapper downloads Gradle 9.8.0 and the build uses Fabric Loom 1.19.7. First build requires network access to the Gradle, Minecraft, Fabric and Maven repositories.

```sh
./gradlew clean build
```

On Windows, run `gradlew.bat clean build`. The JUnit suite covers configuration, player visibility settings, radius selection, biome palettes, material selection, old tile upgrades, surface metadata, branding, throttle hysteresis, texture validation, tile updates, cache persistence, HTTP routes and live events. Run `./gradlew test` for the suite alone. For a local development server, use `./gradlew runServer` and follow Minecraft's EULA prompt if you agree. The optional command `python tools/preview.py` assembles an offline preview from the same web files.

Renderer tests use small generated textures. They check all 16 fence connections, lantern UVs and heights, eight wheat stages, candle upgrades, all four ladder directions, leaf litter masks and ground blending, old layer upgrades, same-length PNG corruption, cache budget changes, visible floor changes, model inheritance, rotation, downsampling, cross-chunk shading, pause and resume, cache eviction, restart, pack changes, and that the HTTP server excludes surface metadata and old pack routes.

To run the browser checks locally, install Python Playwright and Chromium and run `python tools/test_tiles.py`. The test checks the overview, busy-worker retry, live edits, pack changes and detail switch on desktop and mobile layouts.

For a live check, open a fresh browser at a mapped location with `#world=overworld&x=489&z=826&zoom=27` appended to the map URL. At default settings the network panel should show `/tiles/overworld/16/30/51.png` and no resource-pack download. Change a surface block there and watch the map update. Reopening the same view should increase the cache hits in `/lykmap status`. Replace the example coordinates with a mapped location on your own server as needed.
