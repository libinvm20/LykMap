# LykMap technical notes

[Installation](../README.md#install-lykmap) · [Server configuration](server-guide.md#all-settings) · [Commands](server-guide.md#commands)

## Build and test

Use JDK 25. The [Gradle wrapper](../gradle/wrapper/gradle-wrapper.properties) downloads Gradle 9.8.0. The [build](../build.gradle) uses Fabric Loom 1.19.7. The first build needs network access to download dependencies.

| Task | macOS or Linux | Windows Command Prompt |
| --- | --- | --- |
| Build and run the Java tests | `./gradlew clean build` | `gradlew.bat clean build` |
| Run the Java tests only | `./gradlew test` | `gradlew.bat test` |
| Start a development server | `./gradlew runServer` | `gradlew.bat runServer` |

The installable file is `build/libs/lykmap-<version>.jar`. The `-sources.jar` contains source code. For a local Minecraft server, follow its EULA prompt if you agree.

The [JUnit tests](../src/test/java/com/lykcloud/lykmap) cover configuration, privacy defaults, chunk selection, model rendering, cache recovery, older map upgrades, HTTP routes and live updates. The renderer tests use generated textures, so the suite runs without a game world or a downloaded pack.

### Check the default textures

Run `./gradlew checkPack -Ppack=/path/to/minecraft-default-resource-pack-template-original-26.4.1.zip` with the [original template](server-guide.md#fix-missing-textures). The optional task verifies the ZIP checksum, starts the vanilla block registry without a world and checks that every visible state resolves to a nonempty image at 16 pixels per block. It skips air, structure voids, dry invisible light and barrier blocks, and dry walls with no post or sides. The check detects missing images. Use the web map to inspect shapes, colors and placement.

### Check the website

- Run `python tools/preview.py` to build the offline preview. It uses synthetic terrain and simulated players.
- Install Python Playwright and Chromium, then run `python tools/test_tiles.py`. This checks desktop and mobile rendering, busy-worker retries, live edits, reloads, pack changes and the detail switch. You can set `CHROMIUM` to an installed browser executable.
- For a live test, open an explored area at high zoom. With default settings, `#world=overworld&x=489&z=826&zoom=27` should request `/tiles/overworld/16/30/51.png`. The browser should receive a PNG and no resource pack ZIP. Change a surface block, watch the image update and check the cache hits in `/lykmap status` after reopening the view.

### Check old jungle tiles on an empty server

1. Use a disposable copy of a test world with an old LykMap 0.6.2 tile containing hanging vines at least four blocks long. Keep the original tile for each repeat.
2. Start the new build with `upgradeTiles=true` and `pause-when-empty-seconds=4`. Wait for the empty-server pause in the log before opening the map.
3. Run `lykmap pause` in the console. Zoom in on the vines. The old chunk should stay unchanged until you run `lykmap resume`.
4. After resuming, verify that the open map shows the ground without a reload, the log reports a completed tile upgrade and `/api/state` shows an increased map revision with the same `dayTime`. Compare the resulting PNG with a second run using an active server.

## How rendering works

1. Fabric events track loaded chunks. A mixin queues chunks after successful block changes. Repeated changes to one pending chunk share a queue entry.
2. The Minecraft server thread samples surface blocks and visible lower layers, checking a 1.5 ms scheduling budget between chunks. A single expensive chunk can take longer. In the Nether, the sampler looks for an opening below the roof starting at Y 120. Some enclosed columns can remain blank.
3. For a radius scan, the server can also read saved terrain. A worker decodes detached copies. Missing, unfinished and older Minecraft data versions are skipped.
4. One worker processes up to 128 queued snapshots, keeps up to 32 decoded overview tiles in memory and batches writes. Unchanged tiles skip the write. Published PNGs are replaced as complete files.
5. The browser draws the overview first. At higher zoom it requests detailed images for the visible area. A 256 × 256 pixel tile at 16 pixels per block covers one 16 × 16 chunk. The server reads a four-block margin for lighting across edges.

The detail cache key includes the pack, pixel-affecting settings, resolution, location and source columns including the lighting margin. A disk-budget change preserves valid images that fit. Concurrent requests for the same image share the work. Up to 12 distinct detail requests can be in flight. The viewer can keep the previous image while it waits for a retry. Unchanged images can be revalidated with an ETag.

### Colors and shapes

Grass and foliage use biome palettes, color overrides and grass modifiers. Leaf litter uses the dry foliage color. Some tree species have fixed tints. Other biomes use an estimate. Water color depends on biome and depth. Overview colors are independent of the selected resource pack.

At close zoom the renderer projects the model from above, using face texture coordinates, rotations and height. It combines up to four visible layers, stopping at an opaque floor or leaf canopy. The usual search depth is eight blocks. Columns topped by bamboo, vines or sugar cane can reach 64 blocks down. Repeated stalks share a layer so the floor can show through.

- Fences, panes and walls use their actual connections. A standard lantern covers 6 × 6 pixels with a 4 × 4 cap at maximum detail.
- Leaf litter, wildflowers, petals and candles use their amount and other block properties. At overview scale, ground cover blends with the floor. Close views use the model’s transparency.
- Vertical ladders, vines and lichen appear along their supporting edges. When a saved column ends in a vine with no recorded floor, its pack sprite fills the gaps as a temporary preview. The preview adds no shadow geometry. A fresh sample replaces it with the actual surface below. Crops use the stage texture in overhead clusters at the intersections of the crop planes.
- Sugar cane, flowers and other crossed plants use the pack sprite as a flat symbol. The renderer preserves transparent gaps over the sampled ground. Only the tinted part of a mixed model, such as a fern in a clay pot, takes the biome color.
- Chests, shulker boxes and several other special blocks use static top views from entity texture sheets. Heads use standard skins and banners use the base dye. The renderer does not read player profiles, banner patterns or inventories.
- Bamboo uses the pack’s small or large leaf sprite around the stalk tip. Transparent pixels show the sampled terrain below.
- Animated textures use their first square frame. Block entities, custom model loaders, geometry extending outside a block and complex multipart models can differ from the in-game view.

## Resource packs

The [default pack loader](../src/main/java/com/lykcloud/lykmap/DefaultPack.java) checks a fixed file size and SHA-256 checksum. No Minecraft pack artwork is bundled with the mod. See [pack installation](server-guide.md#fix-missing-textures) for the download and custom ZIP instructions.

A custom ZIP can have one wrapper folder above `assets/<namespace>/`. LykMap reads `blockstates/`, `models/block/`, `textures/block/` and selected `textures/entity/` sheets. With automatic downloads enabled, the named ZIP overrides individual assets in the verified template. Both packs contribute to the cache key. Archive limits apply to each ZIP. Missing textures fall back to sampled colors. If a pack fails to load, the overview remains available.

| Limit | Maximum |
| --- | --- |
| Compressed custom ZIP | 32 MiB |
| Expanded archive, including ignored entries | 24 MiB |
| Archive entries | 40,000 |
| Each model or block state JSON | 128 KiB |
| Each other file | 2 MiB |
| Block texture width | 512 pixels |
| Entity sheet | 512 × 512 pixels |

## Saved map data

The server stores explored terrain in `<world>/lykmap/tiles/<dimension>/` and generated detail images in `<world>/lykmap/rendered/`. The detail cache is limited to 32,768 files and the configured disk budget. Overview files grow as the world is explored.

Each overview PNG has one pixel per block. The server strips the following private PNG chunks from web responses.

| Chunk | Version | Contents |
| --- | --- | --- |
| `lyMD` | 1 | One material byte and two height bytes per column, in three compressed planes. |
| `lyBS` | 1 | Two index planes and a UTF-8 palette of up to 2,047 block states. Index zero means missing state data. |
| `lyLS` | 4 | Sparse lower surfaces, original surface tints and flags for chunks that still need upgrading. |

Block IDs and properties are limited to 192 characters per state. The sampler excludes inventories, sign text and block entity data. Version 4 flags older version 2 and 3 chunks containing exposed sugar cane, newly transparent models or changed tints. Version 2 records also need new samples for exposed bamboo and vines. Version 1 records still require a full refresh of mapped chunks. Keep a compatible backup if you plan to downgrade.

## Performance and HTTP

- With compressed object references, 32 overview tiles use about 6 MiB for material and height planes and 8 MiB for top-state references. Each tile with extra layers needs another 256 KiB reference array plus shared records. These figures cover only part of the mod’s memory use. The under-100 MB goal has not been benchmarked on a populated SMP.
- Terrain sampling pauses when average tick time reaches `pauseAboveMspt`. It resumes below the threshold minus 5 ms. Monitor tick time, process memory, disk space and queue length under your own workload.
- The built-in HTTP server provides read-only access. `/api/state` returns a snapshot. The `/events` stream has 32 viewer slots and publishes about once per second while the server ticks. In Minecraft 26.4.1 the empty-server branch returns before Fabric’s end-of-tick event. A mixin runs the same map work after the connection tick on that branch. World simulation stays paused. The normal work budget, TPS protection and explicit map pause still apply.
- On the server, `curl -fsS http://127.0.0.1:8100/api/state` checks the default local endpoint. Responses can contain player coordinates. Review the [access guide](server-guide.md#open-the-map-from-another-device) before publishing a hostname.

## Publish a release

The [GitHub Actions workflow](../.github/workflows/release.yml) runs on pull requests and pushes to `main`, and can be started manually. It builds with Java 25, runs JUnit and browser checks, verifies the packaged mod and uploads the JAR and its SHA-256 checksum as workflow artifacts for 14 days.

To publish a new version, change `mod_version` in [gradle.properties](../gradle.properties) to a new three-part version and merge or push to `main`. The release job uses the built-in GitHub token to create `v<mod_version>`. Only that job gets repository write access. Existing releases are skipped. To retry, open **Actions → Build and release LykMap → Run workflow** on `main`.
