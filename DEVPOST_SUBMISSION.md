# NeuroAtlas XR: DevPost Submission

**Tracks:** PICO Space Program 2027. Best XR App Port. Track A (Android/Kotlin). Best Use of Frontier Models.

## Inspiration
Brain anatomy is taught from flat slices, and browser-based 3D viewers stop at the edge of a canvas. We wanted the brain to stand in the room at eye level, with the wiring between the lobes visible and moving, and we wanted to show what a WebXR style viewer gains when it is rebuilt on the native PICO OS 6 stack instead of being wrapped.

## What it does
- A bilateral 3D human brain built from 87 anatomically placed spheres: frontal, parietal, temporal and occipital lobes, cerebellum, thalamus and a brainstem made of a cylinder and two capsules.
- Five white-matter tracts as multi-segment 3D bundles: Arcuate Fasciculus, Corticospinal Tract, Corpus Callosum, Optic Radiation and Default Mode Network, with impulse spheres that travel faster on faster tracts.
- Three modes: Anatomical (opaque colour-coded lobes), Connectome (glass cortex over glowing tracts) and fMRI BOLD (a simulated activation heat map for four tasks with z-scores and latency). In every mode the focused lobe is wrapped in halo shells and lit by accent lights placed outside each hemisphere.
- A planar neuro-workbench with a live rotating projection and KPIs for lobe volume, BOLD z-score, conduction velocity and active tracts.
- Three detached Subwindows: the XR port audit, tract telemetry, and a Frontier AI neuro-clinical copilot.

## The port: WebXR / OpenXR to native PICO Spatial SDK
This is our **Best XR App Port** entry. The starting point is the architecture every WebXR brain viewer shares: a Three.js scene graph, a DOM overlay, an `immersive-ar` session and a canvas. We did not wrap that in a WebView. Each construct was replaced by its native PICO Spatial SDK 6.2.8 counterpart:

| Legacy construct | Native replacement | What it buys |
|---|---|---|
| Three.js `Object3D` tree with one mesh and geometry per gyrus, tube and pulse | Spatial ECS with pooled `ModelEntity` lists sharing 5 meshes | 228 entities are created once. Switching lobe, mode or BOLD task creates no mesh, material or entity |
| DOM overlay HUD | `AttachmentPanel` with live SpatialUI | The HUD is a real panel in the scene, placed beside the brain so it never covers it |
| `navigator.xr` `immersive-ar` session | `Stage` with `StageStyle.Mixed` and `Immersion(default = 20, min = 0, max = 100)` | Passthrough blending is done by the system compositor |
| Canvas viewport in a page | `WindowContainer(form = Form.Volumetric)` with a `Toolbar` | The brain is a bounded volume the user can place in the room |
| Popup windows or iframes | `Subwindow` | Port audit, tract telemetry and copilot float next to the workbench |
| Hand-written controller raycasts | `detectSpatialDragGesture`, `detectSpatialScaleGesture` | Rotate and pinch-scale with system gestures |
| Manual browser testing | 38 Gradle JUnit tests of a pure-Kotlin engine (a `pico-cli` emulator pass is the follow-up step) | The anatomy, tract math and port figures are checked on every build |

The app audits itself: the XR Port Architecture & Migration Audit subwindow shows this mapping and a modeled comparison for Connectome mode with the Frontal lobe focused, the busiest state the scene can reach (135 legacy draw calls against 23 native mesh and material batches, 62 mesh allocations per mode toggle against 0). Those figures are modeled design estimates, not device measurements, and the subwindow says so next to the numbers. No legacy build was benchmarked.

## How we built it
Kotlin, Compose SpatialUI and PICO Spatial SDK 6.2.8, with no Material dependency. A pure-Kotlin `NeuroEngine` holds the atlas in MNI / Talairach style millimetres and does all the math: mirroring, lobe centroids, geodesic tract lengths, conduction delay (length divided by velocity), a double-gamma haemodynamic response, block-design BOLD z-scores, scaling to scene metres, shortest-arc quaternions for tube segments and arc-length interpolation for the impulses. The 3D stage reads that engine and only moves pooled entities. Coding agents built it over SSH on a remote build host (see `AGENTIC_WORKFLOW.md`).

## Frontier model use
The copilot subwindow sends the focused lobe, its BOLD z-scores for both hemispheres with the laterality index and neural latency, and every active tract's length, velocity and delay to a Cloudflare Worker. The Worker runs `@cf/meta/llama-3.3-70b-instruct-fp8-fast` on Workers AI with a system prompt that restricts the answer to the supplied telemetry and treats the request content as data. Three tasks are offered: `Lesion`, `Pathways` and `fMRI`. If the model is unavailable the Worker returns a deterministic clinical brief built from the same telemetry, and the app has an offline brief of its own, so the panel always answers. An approximate rate limit in front of the model call answers large request floods with deterministic briefs.

## Challenges
- Making 87 spheres read as a brain from every angle, with exact left and right symmetry and sulcus accents that sit in the grooves.
- Keeping the port audit honest: the pool constants and draw-call model had to describe the scene that is really built, so unit tests now tie them to the atlas.
- Working without an emulator in the build loop, which meant staying on SDK call patterns that were already proven or confirmed against the SDK signatures.
- A model alias that Cloudflare deprecated (`llama-3.1-8b-instruct`), replaced by the 70B Llama 3.3 model.

## What's next
Subject-specific atlases from real parcellations, tractography imported from diffusion MRI, hand-tracked lesion placement, and measured frame timings on the headset to replace the modeled estimates.

Educational use only. Not a medical device and not medical advice. Anatomical values are representative teaching approximations.
