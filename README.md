# NeuroAtlas XR v1.0.0

A 3D brain and connectome explorer for the **PICO Space Program 2027** hackathon, written in Kotlin with Compose SpatialUI on the **PICO OS 6 Spatial SDK 6.2.8**. It is the native port of a WebXR / OpenXR style scene-graph design: every legacy construct (Three.js scene graph, DOM overlay HUD, `immersive-ar` session, canvas viewport, popup panels) is replaced by its native PICO counterpart. It targets **Best XR App Port**, **Track A (Android/Kotlin)** and **Best Use of Frontier Models**. The UI uses PICO SpatialUI only: the project imports and declares no Material library.

- Package: `com.bedirai.neuroatlas`, version 1.0.0 (versionCode 1)
- Pure-Kotlin `NeuroEngine` (imports only `kotlin.math`): 6 regions, 87 atlas spheres, 5 white-matter tracts, 3 visual modes, 4 fMRI BOLD tasks, scene math and the port audit model
- 3D Mixed-Reality stage and volumetric container (`Neuro3DStage.kt`) built from 228 pooled ECS entities that share 5 meshes
- Planar neuro-workbench (`NeuroAtlasUI.kt`) with a live rotating 2D projection, KPI strip, TabBar and three detached Subwindows
- Cloudflare Workers AI copilot in `backend/` (deployed as `https://neuroatlas-ai.bedir-ai.workers.dev`)

## The port: WebXR / OpenXR scene graph to native PICO Spatial SDK 6.2.8

The legacy column describes the usual WebXR / Three.js architecture for this kind of viewer. No legacy code ships in this repository and no legacy build was benchmarked.

| Concern | Legacy WebXR / OpenXR scene graph | Native PICO Spatial SDK 6.2.8 in this app |
|---|---|---|
| Scene graph | Three.js `Object3D` tree, one `Mesh` and geometry per gyrus, tube and pulse | Spatial ECS: pooled `ModelEntity` lists sharing a unit sphere and a unit cylinder mesh |
| HUD | DOM overlay or a textured quad redrawn by hand | `AttachmentPanel`: a live SpatialUI panel anchored beside the brain |
| Mixed reality | `navigator.xr` `immersive-ar` session with manual passthrough handling | `Stage` opened with `openStage(STAGE_ID, StageStyle.Mixed)` and blended by the system compositor |
| 3D window | Canvas viewport inside a flat browser page | `WindowContainer(form = Form.Volumetric)`: a bounded volume placed in the room, with a `Toolbar` |
| Side panels | Popup windows or iframes | `Subwindow`: detached native panels for the port audit, tract telemetry and the copilot |
| Mode switch | Disposes and rebuilds tube geometry and materials | No mesh, material or entity is created after the scene build: only enabled flags, colours and transforms change |
| Input | Raycasts from XR controllers written by hand | `detectSpatialDragGesture` and `detectSpatialScaleGesture` on the scene root |
| Verification | Manual testing in a browser | Gradle JUnit tests of the pure-Kotlin engine on every build. A `pico-cli` emulator pass is a follow-up step for the project coordinator and is not scripted in this repository |

### Modeled port metrics

These figures are **modeled design estimates, not device measurements**. They come from `NeuroEngine.portMetrics()` and are shown with the same caveat in the XR Port Audit subwindow.

| Metric (Connectome mode, Frontal lobe focused) | Legacy model | Native model |
|---|---|---|
| Draw calls | 135 | 23 (5.9x fewer) |
| Frame time | 19.13 ms (52 fps) | 10.73 ms (93 fps), 1.78x faster |
| Mesh allocations per mode toggle | 62 | 0 |
| Unique meshes | 165 | 5 |

Basis: the legacy model issues one draw call and owns one geometry per visible un-instanced mesh. The draw call and frame time rows describe the busiest state the scene can reach, Connectome mode with the Frontal lobe focused. That state enables 135 objects: 60 glass gyri, 3 brainstem segments, 38 tube segments, 18 impulse spheres on the 6 active tract paths and the 16 halo shells of the frontal lobe. No lobe activates all 8 tract paths, so the 24 pooled impulse spheres never run together. `NeuroEngine.enabledPoolEntities` returns the enabled count for every lobe and mode, and a unit test pins it. The allocation row counts the whole tube and impulse sphere set (38 + 24), which the legacy model rebuilds when the visual mode changes. The native model counts one batch per shared mesh and material pair over the enabled pooled entities, assuming the runtime batches entities that share a mesh and material. Frame time is modeled as 9.0 ms base plus 0.075 ms per draw call. The pooled entity count (228) and the mesh count (5) are not estimates: they are what `Neuro3DStage.kt` builds, and a unit test keeps the constants equal to the atlas.

## Six regions

| Region | Functions | Volume (cm³) |
|---|---|---|
| Prefrontal / Frontal Lobe | Executive function, Broca's area, primary motor cortex | 440 |
| Parietal Lobe | Somatosensory integration, spatial attention | 225 |
| Temporal Lobe | Auditory processing, Wernicke's area, hippocampal memory | 230 |
| Occipital Lobe | Primary visual cortex V1 to V4 | 115 |
| Cerebellum | Fine motor coordination and balance | 140 |
| Brainstem & Thalamus Relay | Autonomic homeostasis and sensory gateway | 40 |

The atlas is 87 spheres in MNI / Talairach style millimetre coordinates: 58 mirrored gyri (every left sphere has an exact right mirror), 5 midline structures and 24 sulcus accents along the central sulcus, the Sylvian fissure and the parieto-occipital sulcus.

## Five white-matter tracts

| Tract | Connects | Length (mm) | Velocity (m/s) | Delay (ms) | Myelination |
|---|---|---|---|---|---|
| Arcuate Fasciculus | Broca's area and Wernicke's area (left) | 95.3 | 35 | 2.72 | 0.80 |
| Corticospinal Tract | Precentral gyrus to medullary pyramid | 117.9 | 60 | 1.96 | 0.95 |
| Corpus Callosum | Left and right superior frontal cortex | 83.0 | 10 | 8.30 | 0.70 |
| Optic Radiation | Lateral geniculate nucleus to V1 | 99.0 | 25 | 3.96 | 0.85 |
| Default Mode Network | Medial prefrontal, posterior cingulate, angular gyrus, lateral temporal | 198.4 | 15 | 13.23 | 0.65 |

Length is the geodesic length of the multi-segment polyline. Conduction delay is length divided by velocity (mm divided by m/s gives ms). Bilateral tracts expand to mirrored left and right paths: 8 paths and 38 tube segments in total.

## Three visual modes

- **Anatomical**: opaque colour-coded PBR lobes, sulcus accents, brainstem and cerebellum. The focused lobe brightens.
- **Connectome**: glass cortex (`BlendingMode.TRANSPARENT`, opacity 0.26, the focused lobe included) revealing the tract tubes. Tracts of the focused lobe glow gold, the others neon cyan, and impulse spheres travel along the active pathways, faster on faster tracts.
- **fMRI BOLD**: a deterministic block-design BOLD model (double-gamma haemodynamic response) colours each lobe and hemisphere through a cool-to-hot ramp of its z-score. Four tasks: Language Task, Visual-Spatial, Motor Execution, Resting DMN. Pressing `fMRI` again advances the task.

Focus highlight, in every mode: the focused lobe is wrapped in halo shells (one thin shell per gyrus, both hemispheres) and lit by accent point lights. Shells and lights take the lobe colour. In fMRI BOLD mode they are neutral white, because colour there encodes the z-score.

## 3D stage and volume

`Neuro3DStage.kt` builds the whole scene once and then only toggles enabled flags, material colours and transforms.

| Pool | Entities |
|---|---|
| Opaque gyrus spheres | 60 |
| Glass twin gyrus spheres | 60 |
| Sulcus accent spheres | 24 |
| Brainstem segments (midbrain cylinder, pons capsule, medulla capsule) | 3 opaque + 3 glass |
| Tract tube segments | 38 |
| Impulse spheres (3 per path) | 24 |
| Halo shells | 16 |
| **Total pooled entities** | **228** |

They share 5 meshes: a unit sphere, a unit cylinder and one mesh per brainstem segment. Lighting is a warm key light, a cool rim light and two accent point lights that follow the focused lobe: one outside each hemisphere cluster, or a single light below the medulla for the midline brainstem relay. `NeuroEngine.accentLightsMm` computes the positions, 20 mm outside the lobe surface in atlas scale. Closing the stage or the volume destroys the entities and closes every mesh and material.

- **Mixed-Reality stage** `neuro_3d_stage` (`Immersion(default = 20, min = 0, max = 100)`): the brain sits at `(-0.34, 1.40, -1.72)` and the `AttachmentPanel` HUD at `(0.68, 1.42, -1.78)`, yaw -16 degrees, scale 1.42, so the HUD never covers the brain. Entering runs `openStage(STAGE_ID, StageStyle.Mixed)`, `delay(150L)`, `minimizeWindowContainer()`. Exiting runs `closeStage()`, `restoreWindowContainer()`.
- **Volumetric container** `neuro_3d_volume` (`Form.Volumetric`) with a floating `Toolbar`.
- Drag rotates the brain, pinch scales it (0.4x to 2.2x), and auto-spin can be toggled.

## Workbench and subwindows

The planar workbench has a 436 dp control column (stage and volume launchers, six lobe buttons, three mode buttons, three inspector buttons) and a main panel with the live rotating projection, an axial inset, the clinical summary of the focused lobe and four KPI tiles: `LOBE VOLUME cm³`, `BOLD Z-SCORE`, `CONDUCTION m/s`, `ACTIVE TRACTS`.

1. **XR Port Architecture & Migration Audit**: the side-by-side legacy and native comparison and the modeled port metrics with their basis.
2. **White-Matter Connectome & Tract Telemetry**: length, conduction velocity, conduction delay, myelination index and lesion deficit per tract, with the active tracts marked.
3. **Frontier AI Neuro-Clinical Copilot**: `Lesion`, `Pathways` and `fMRI` buttons that send the computed telemetry to the Worker: lobe volume, BOLD z-scores for the left and right hemisphere, the laterality index with its classification (left-dominant, right-dominant or bilateral at a 0.2 threshold), the neural latency and every active tract. A label above each answer names the lobe, mode and task it was requested for. Markdown `**` markers are stripped before the answer is shown.

## Frontier model backend

`backend/index.js` is a Cloudflare Worker with a Workers AI binding.

- `GET /health`: service, version and model.
- `POST /api/neuro-copilot`: body `{ task, question, telemetry }`. The model is `@cf/meta/llama-3.3-70b-instruct-fp8-fast`. If the model call fails or returns nothing, the Worker answers with a deterministic clinical brief built from the same telemetry (`source: "deterministic-fallback"`). In that case `upstreamError` holds a fixed code (`model_error`, `empty_model_response`, `rate_limited`, `ai_binding_unavailable` or `force_fallback`); upstream error text is only written to the Worker log. The app has its own offline brief for when the network is unreachable.
- Flood guard: two Workers Rate Limiting bindings sit in front of the model call (10 calls per 60 s per client address, 60 per 60 s for all callers). A limited request gets the deterministic brief. The binding is approximate and counts per Cloudflare location. In live checks it limited 49 of 120 requests sent within 12 seconds, and it limited neither a burst of 24 requests in 4 seconds nor a slow stream of one request every two seconds, so it only cuts large floods and is not a strict quota. The endpoint is public and has no caller identity; a strict cap would need a Durable Object counter or a gateway-level limit.

The Worker stores no credentials: Workers AI is reached through the account binding.

## Build and test

```
ANDROID_HOME=/home/ubuntu/android-sdk ./gradlew clean testDebugUnitTest assembleDebug --no-daemon --offline
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Deploy the Worker from `backend/` with `npx wrangler deploy`, and run its tests there with `node --test` (Node 22, no dependencies).

Dependency note: the debug build type includes `androidx.compose.ui:ui-tooling`, which brings in `androidx.compose.material:material:1.0.0` transitively. No project source uses it, and the release runtime classpath does not contain it.

## Verification summary

- **Unit tests:** 38 JUnit 4 tests in `NeuroEngineTest.kt` pass with 0 failures and 0 errors. They cover the six lobes, bilateral symmetry, tract connectivity, geodesic lengths, conduction delay, BOLD z-scores, the haemodynamic response, the heat ramp, port metric ratios, pool sizes, the entities enabled per lobe and mode, halo assignment, accent light placement, coordinate scaling, segment quaternions, path interpolation, the copilot telemetry payload and the offline copilot brief.
- **Worker tests:** 12 `node --test` cases in `backend/index.test.mjs` pass. They run the fetch handler with stubbed bindings and cover the deterministic fMRI brief, the prompt and telemetry passed to the model, the fixed fallback codes, the rate limit path and request validation.
- **Build:** `clean testDebugUnitTest assembleDebug` ends with BUILD SUCCESSFUL and produces the debug APK.
- **Live backend:** `GET /health` and `POST /api/neuro-copilot` both returned HTTP 200 with valid JSON, the latter answered by `@cf/meta/llama-3.3-70b-instruct-fp8-fast`.
- Emulator and headset QA, screenshots and publication are done by the project coordinator after this build and are not claimed here.

## Semantic IDs

Workbench: `launch_3d_stage_btn`, `launch_3d_volume_btn`, `lobe_frontal`, `lobe_parietal`, `lobe_temporal`, `lobe_occipital`, `lobe_cerebellum`, `lobe_brainstem`, `mode_anatomy`, `mode_tracts`, `mode_fmri`, `toggle_port_subwindow`, `toggle_tracts_subwindow`, `toggle_copilot_subwindow`.
Copilot: `copilot_lesion`, `copilot_pathways`, `copilot_fmri`.
3D stage panel: `stage_lobe_frontal`, `stage_lobe_parietal`, `stage_lobe_temporal`, `stage_lobe_occipital`, `stage_lobe_cerebellum`, `stage_lobe_brainstem`, `stage_mode_anatomy`, `stage_mode_tracts`, `stage_mode_fmri`, `stage_spin`, `stage_exit_btn`.
Volume toolbar: `volume_next_lobe`, `volume_cycle_mode`, `volume_spin`, `volume_close`.

## Data provenance

The sphere atlas is a stylised teaching model laid out by hand in MNI / Talairach style coordinates. It is not derived from a scan or a published parcellation. Lobe volumes, tract node positions, conduction velocities, myelination indices and BOLD activation weights are representative atlas-style approximations chosen for education. The BOLD time series is simulated: a block design convolved with a canonical haemodynamic response plus a fixed ripple, with no randomness and no patient data.

## Disclaimer

NeuroAtlas XR is an educational tool. It is not a medical device and must not be used for diagnosis, surgical planning or treatment decisions. Copilot answers are generated text for learning, not medical advice.

## License

MIT, see `LICENSE`.

## Live PICO OS 6 Emulator Screenshots (`6.2.1`)

All screenshots below are captured directly from the official PICO OS 6 Emulator (`6.2.1`, ARM64) running `com.bedirai.neuroatlas` v1.0.0 with zero crashes:

| Spatial Neuro-Workbench (Sagittal + Axial) | XR Port Architecture & Migration Audit Subwindow |
|---|---|
| ![Workbench](docs/screenshots/01_workbench.png) | ![XR Port Audit](docs/screenshots/02_subwindows_port.png) |

| 3D Mixed-Reality Stage — Anatomical Cortex | 3D Mixed-Reality Stage — Translucent Glass Connectome |
|---|---|
| ![Anatomy 3D](docs/screenshots/03_stage_anatomy.png) | ![Glass Connectome](docs/screenshots/04_stage_tracts.png) |

| 3D Mixed-Reality Stage — fMRI BOLD + 6DoF | Native PICO OS 6 3D Volume Container |
|---|---|
| ![fMRI BOLD](docs/screenshots/05_stage_fmri_6dof.png) | ![3D Volume](docs/screenshots/06_volume_container.png) |

## Verification Summary
- **Unit & Worker Tests:** `38/38` JUnit 4 tests (`NeuroEngineTest.kt`) + `12/12` Node.js Worker tests (`index.test.mjs`) — `0` failures, `0` errors
- **Live AI Backend:** `https://neuroatlas-ai.bedir-ai.workers.dev/health` (`HTTP 200`), `POST /api/neuro-copilot` (`@cf/meta/llama-3.3-70b-instruct-fp8-fast` + deterministic telemetry fallback)
- **APK Release:** Installable debug APK `neuroatlas-xr-v1.0.0-debug.apk` in GitHub Release `v1.0.0`
