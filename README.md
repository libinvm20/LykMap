# LykMap

[![Build and release](https://github.com/libinvm20/LykMap/actions/workflows/release.yml/badge.svg)](https://github.com/libinvm20/LykMap/actions/workflows/release.yml) · [Download the latest JAR](https://github.com/libinvm20/LykMap/releases/latest)

A server-side, two-dimensional web map for Campfire SMP by LykCloud. Runs in the Minecraft process with no client mod, database, Node.js installation or separate web server.

## Install on the server

Tested with **Minecraft Java Edition 26.4.1**, **Java 25**, **Fabric Loader 0.20.1** and **Fabric API 0.170.1+26.4.1**. Use a dedicated Fabric server. Check the loader version in its startup log.

1. Back up the world and stop the server cleanly. For a first test, a copy of the world works well.
2. Put the `lykmap-<version>.jar` from [Releases](https://github.com/libinvm20/LykMap/releases/latest) in the server's `mods/` directory alongside the matching Fabric API. Only install one copy of each. If building from source, use the JAR in `build/libs/` without the `-sources` suffix.
3. Start the server. Look for `LykMap listening at 127.0.0.1:8100` and run `lykmap status` in the server console.
4. Join the server and explore. Try `/lykmap render` to refresh all currently loaded chunks. Check the local map at [http://127.0.0.1:8100/](http://127.0.0.1:8100/).

Only loaded chunks can be sampled. A server that has been empty since startup can have zero loaded chunks. Old regions appear as they load again, and previously mapped areas stay on disk. No command in this mod generates chunks or reads unopened region files.

## View a remote server

For a private check from a Windows computer, forward the web port over SSH. Replace the SSH port and login with your actual values. Keep the terminal open.

```cmd
ssh -N -L 8100:127.0.0.1:8100 -p 22 USER@YOUR_VPS_HOST
```

Open [http://127.0.0.1:8100/](http://127.0.0.1:8100/) on that computer. On the server itself, `curl -fsS http://127.0.0.1:8100/api/state` returns the current map data.

For a Campfire SMP hostname, use a dedicated subdomain at the root path. If cloudflared shares the same network namespace as Minecraft, keep the default bind address. First configure a [Cloudflare Access self-hosted application](https://developers.cloudflare.com/cloudflare-one/access-controls/applications/http-apps/self-hosted-public-app/) for the hostname and allow the people you want on the map. Then add a [published application route](https://developers.cloudflare.com/tunnel/get-started/) to your tunnel using HTTP and service address `127.0.0.1:8100`. Set `publicUrl=https://map.example.com/` to the real hostname in the configuration and reload.

**Privacy** – Anyone with access to the origin can see the map, markers and any enabled player coordinates. The HTTP service provides read-only access with no built-in login or TLS. Keep it on loopback and use access controls for remote viewing. A public URL setting alone just changes the command reply. Protect the entire host, including `/events`, `/api/state` and `/tiles/`. Disable proxy buffering for the event stream and avoid caching dynamic responses.

## Use the map

- Drag or use the arrow keys to pan. Zoom with the mouse wheel, double-click, pinch, or the plus and minus buttons. North is up. Coordinates show the cursor location or the view center.
- Use the top dimension selector to open the Overworld, Nether or End. The house button returns to world spawn.
- Search players or markers. Select a row to center once. Use the target icon or select a player on the map to follow them across dimensions. Drag, press Escape, or close the follow bar to stop.
- Open Layers to toggle players, markers and the 16-block chunk grid. The mobile player list starts collapsed.
- The standalone preview contains generated example terrain and simulated players. The mod contains no sample player data or synthetic terrain.

## Commands

Use a leading slash in chat. Omit it in the server console. All operations except `url` require Minecraft's administrator command permission.

| Command | Result |
| --- | --- |
| `/lykmap status` | Shows state, loaded and queued chunks, samples, PNG writes and I/O errors. |
| `/lykmap render` | Schedules one pass over the currently loaded chunks, respecting pause and load limits. |
| `/lykmap pause` | Pauses new terrain sampling. Already queued PNG work finishes and the website stays up. |
| `/lykmap resume` | Resumes sampling when the tick budget allows. |
| `/lykmap reload` | Reads the configuration and custom markers. Invalid settings leave a running map intact. |
| `/lykmap stop` | Stops HTTP and drains the tile worker. Keeps cached PNGs. |
| `/lykmap start` | Reads the configuration and starts the map again. |
| `/lykmap url` | Shows the configured public URL or the local URL. |

## Configuration

The first startup creates `config/lykmap.properties` in UTF-8. Use a unique property name per marker. Marker positions use block coordinates in the indicated dimension.

```properties
bind=127.0.0.1
port=8100
publicUrl=
title=Campfire SMP
autoStart=true
showPlayers=true
showSkins=true
chunksPerTick=2
pauseAboveMspt=45
# marker.market=overworld,120,-45,Market
# marker.hub=nether,0,0,Portal hub
# marker.gateway=end,20,-8,End gateway
```

- Set `autoStart=false` to start manually on future boots. Changes to this setting take effect next boot. If the map is already stopped use `/lykmap start`.
- Set `showPlayers=false` to omit the player list and positions from all responses. Spectators and invisible players are skipped. Third-party vanish integrations have not been tested.
- With `showSkins=true`, the browser loads the face and hat from the player's profile texture on `textures.minecraft.net`. It contacts that host directly. Offline profiles or missing textures get a generated pixel face. Set the option to false to avoid texture requests.
- `chunksPerTick` accepts 1 to 8. For a busy server, start at 1. `pauseAboveMspt` accepts 10 to 50 milliseconds. Sampling pauses at the threshold and resumes below the threshold minus 5 ms.
- The live stream has 32 viewer slots. It publishes approximately once a second while the server ticks. If Minecraft suspends ticks while empty the HTTP server still serves cached terrain.
- Cache files live below `<world>/lykmap/tiles/{overworld,nether,end}/`. Disk use grows with exploration. To reset the map, stop the mod and move its tiles directory aside, then start it again. Keep the world region files intact.

## Rendering and performance

Fabric chunk lifecycle events track which chunks are safe to read. One mixin listens to successful block changes and adds affected loaded chunks to a deduplicated queue. The server thread samples one color and elevation per column using chunk-local heightmaps, biome data and map colors. It checks a 1.5 ms scheduling budget between chunks. One expensive chunk can take longer. The Nether view skips the roof and samples the first surface below an opening from Y 120. Some enclosed columns can remain blank. Grass and foliage use server-side climate estimates and biome color overrides.

One worker consumes up to 128 queued snapshots. It shades pixels, keeps up to 32 decoded 256-by-256 tiles, batches writes and skips unchanged images. Each pixel represents one block. PNGs are published by file replacement. The HTTP server uses Java's built-in HTTP implementation and server-sent events. Browser clients request visible tiles and refresh changed tiles. No external map library is needed.

The additional-memory goal of under 100 MB has not been benchmarked on a populated SMP. An isolated test JVM heap limit is not a measurement of the mod's footprint. For production testing monitor server tick time, process memory, disk space and the queue with a representative player load.

## GitHub Actions

Pull requests and pushes to `main` run the Java 25 build and tests. The workflow checks the packaged mod metadata and web resources, then saves the installable JAR and its SHA-256 checksum as workflow artifacts for 14 days.

On `main`, a successful build publishes a GitHub Release tagged `v<mod_version>` for each new version in `gradle.properties`. For the next release, change `mod_version` to a new three-part version such as `0.1.1` and merge or push to `main`. Existing releases stay unchanged. You can retry from **Actions → Build and release LykMap → Run workflow** on `main`. Only the release job gets repository write access. It uses the built-in GitHub token.

## Build and test

Use a JDK 25 installation. The supplied wrapper downloads Gradle 9.8.0 and the build uses Fabric Loom 1.19.7. First build requires network access to the Gradle, Minecraft, Fabric and Maven repositories.

```sh
./gradlew clean build
```

On Windows, run `gradlew.bat clean build`. The JUnit suite covers configuration, permission-independent data handling, throttle hysteresis, texture validation, tile updates, cache persistence, HTTP routes and live events. Run `./gradlew test` for the suite alone. For a local development server, use `./gradlew runServer` and follow Minecraft's EULA prompt if you agree. The optional command `python tools/preview.py` assembles an offline preview from the same web files.

Tested locally on a temporary world with all eight commands, a block edit and PNG refresh, cache reuse, custom marker reload, and all three dimension endpoints. Administrators loaded a small area explicitly during the tests. The mod itself never requests chunk loads. A connected player's authenticated skin and a production tunnel were not tested.
